#!/usr/bin/env bash
# 🔧 MCRe：编译 mcre_imgui（Dear ImGui 薄封装）全部平台动态库
#
# 用法：build_all.sh [输出目录]        默认 <repo>/build/native
# 环境变量：
#   ANDROID_NDK_HOME / ANDROID_NDK     NDK 根目录（android 目标；r27d 实测）
#   MCRE_NATIVE_REQUIRE_ALL=1          缺任何一个目标 → 失败（CI 用）
#
# 输出目录名 = NativePlatform.key()：
#   linux-x64        x86_64 glibc     （x86_64-linux-gnu-g++ 或 x64 宿主 g++）
#   linux-aarch64    aarch64 glibc    （aarch64-linux-gnu-g++ 或 aarch64 宿主 g++）
#   android-aarch64  bionic arm64     （NDK）
#   android-arm      bionic armv7     （NDK）
#   windows-x64      mingw-w64 dll    （x86_64-w64-mingw32-g++）
#   （macOS 需要 macOS SDK / osxcross，不在此脚本范围）

set -uo pipefail
cd "$(dirname "$0")"

OUT=${1:-"$(cd ../../.. && pwd)/build/native"}
mkdir -p "$OUT"

SRCS=(mcre_imgui.cpp imgui/imgui.cpp imgui/imgui_draw.cpp imgui/imgui_tables.cpp imgui/imgui_widgets.cpp imgui/imgui_demo.cpp imgui/backends/imgui_impl_opengl3.cpp)
INC=(-I imgui -I imgui/backends)

FAILED=0
BUILT=()
SKIPPED=()

have_cmd() { command -v "$1" >/dev/null 2>&1; }

# ---------- Linux（glibc） ----------
build_linux() {
  local key=$1 cc=$2
  local out="$OUT/$key/libmcre_imgui.so"
  mkdir -p "$(dirname "$out")"
  local extra_srcs=()
  local extra_flags=()
  # Vulkan 后端（imgui_impl_vulkan）：有 vulkan 头才编（无头 → 只有 GL）
  if printf '#include <vulkan/vulkan.h>\nint main(){return 0;}\n' | "$cc" -x c++ - -lvulkan -o /dev/null >/dev/null 2>&1; then
    extra_srcs+=(imgui/backends/imgui_impl_vulkan.cpp)
    extra_flags+=(-DMCRE_IMGUI_WITH_VULKAN=1 -lvulkan)
  fi
  echo "==> [$key] $cc ${extra_srcs[*]:-}"
  if "$cc" -std=c++17 -O2 -fPIC -shared "${INC[@]}" "${SRCS[@]}" "${extra_srcs[@]}" "${extra_flags[@]}" -o "$out"; then
    BUILT+=("$key")
  else
    FAILED=1
  fi
}

HOST_ARCH=$(uname -m)
if have_cmd x86_64-linux-gnu-g++; then
  build_linux linux-x64 x86_64-linux-gnu-g++
elif [ "$HOST_ARCH" = "x86_64" ] && have_cmd g++; then
  build_linux linux-x64 g++
else
  SKIPPED+=(linux-x64)
fi

if have_cmd aarch64-linux-gnu-g++; then
  build_linux linux-aarch64 aarch64-linux-gnu-g++
elif [ "$HOST_ARCH" = "aarch64" ] && have_cmd g++; then
  build_linux linux-aarch64 g++
else
  SKIPPED+=(linux-aarch64)
fi

# ---------- Android（bionic，NDK） ----------
NDK=${ANDROID_NDK_HOME:-${ANDROID_NDK:-}}
if [ -z "$NDK" ]; then
  for cand in /tmp/ndk/android-ndk-r27d "$HOME/ndk/android-ndk-r27d"; do
    if [ -d "$cand" ]; then NDK=$cand; break; fi
  done
fi

android_build() {
  local key=$1 triple=$2 arch=$3
  local prebuilt="${NDK:+$NDK/toolchains/llvm/prebuilt/linux-x86_64}"
  if [ -z "$NDK" ] || [ ! -d "$prebuilt/sysroot" ]; then
    echo "跳过 [$key]：未找到 NDK（设 ANDROID_NDK_HOME）"
    SKIPPED+=("$key")
    return 0
  fi
  local out="$OUT/$key/libmcre_imgui.so"
  mkdir -p "$(dirname "$out")"
  local wrapper="$prebuilt/bin/${triple}-clang++"
  local clang_ver
  clang_ver=$(ls "$prebuilt/lib/clang" 2>/dev/null | head -1)
  local resdir="$prebuilt/lib/clang/$clang_ver"
  local cc
  if [ -x "$wrapper" ] && "$wrapper" --version >/dev/null 2>&1; then
    cc="$wrapper"                     # NDK 自带 prebuilt clang（x86_64 宿主）
  elif have_cmd clang++; then
    cc=clang++                        # 宿主 clang + NDK sysroot（aarch64 宿主等）
  else
    echo "跳过 [$key]：既没有可用的 NDK clang，也没有系统 clang++"
    SKIPPED+=("$key")
    return 0
  fi
  local extra_srcs=()
  local extra_flags=()
  # Vulkan 后端（imgui_impl_vulkan）：NDK sysroot 有 vulkan 头才编
  if printf '#include <vulkan/vulkan.h>\nint main(){return 0;}\n' | "$cc" --target="$triple" --sysroot="$prebuilt/sysroot" -resource-dir="$resdir" --rtlib=compiler-rt -x c++ - -lvulkan -fuse-ld=lld -o /dev/null >/dev/null 2>&1; then
    extra_srcs+=(imgui/backends/imgui_impl_vulkan.cpp)
    extra_flags+=(-DMCRE_IMGUI_WITH_VULKAN=1 -lvulkan)
  fi
  echo "==> [$key] $cc --target=$triple ${extra_srcs[*]:-}"
  if "$cc" --target="$triple" --sysroot="$prebuilt/sysroot" -resource-dir="$resdir" --rtlib=compiler-rt \
      -std=c++17 -O2 -fPIC -shared -static-libstdc++ "${INC[@]}" "${SRCS[@]}" "${extra_srcs[@]}" \
      -L"$resdir/lib/linux/$arch" -lunwind "${extra_flags[@]}" -fuse-ld=lld -o "$out"; then
    BUILT+=("$key")
  else
    FAILED=1
  fi
}

android_build android-aarch64 aarch64-linux-android24 aarch64
android_build android-arm armv7a-linux-androideabi24 arm

# ---------- Windows（mingw-w64） ----------
MINGW_CC=""
for c in x86_64-w64-mingw32-g++ x86_64-w64-mingw32-g++-posix x86_64-w64-mingw32-g++-win32; do
  if have_cmd "$c"; then MINGW_CC=$c; break; fi
done
if [ -n "$MINGW_CC" ]; then
  out="$OUT/windows-x64/mcre_imgui.dll"
  mkdir -p "$(dirname "$out")"
  echo "==> [windows-x64] $MINGW_CC"
  if "$MINGW_CC" -std=c++17 -O2 -shared -static-libgcc -static-libstdc++ "${INC[@]}" "${SRCS[@]}" -o "$out"; then
    BUILT+=("windows-x64")
  else
    FAILED=1
  fi
else
  SKIPPED+=(windows-x64)
fi

# ---------- 汇总 ----------
echo "==== mcre_imgui native build summary ===="
echo "built:   ${BUILT[*]:-<none>}"
echo "skipped: ${SKIPPED[*]:-<none>}"

if [ "${MCRE_NATIVE_REQUIRE_ALL:-0}" = "1" ]; then
  for k in linux-x64 linux-aarch64 android-aarch64 android-arm windows-x64; do
    case " ${BUILT[*]:-} " in
      *" $k "*) ;;
      *) echo "❌ MCRE_NATIVE_REQUIRE_ALL=1 但缺少目标：$k"; FAILED=1 ;;
    esac
  done
fi

exit $FAILED
