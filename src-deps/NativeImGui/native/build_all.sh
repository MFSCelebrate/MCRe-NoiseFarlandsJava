#!/usr/bin/env bash
# 🔧 MCRe：编译 mcre_imgui（Dear ImGui 薄封装）全部平台动态库 —— CMake 驱动
#
# 用法：build_all.sh [输出目录]        默认 <repo>/build/native
# 环境变量：
#   ANDROID_NDK_HOME / ANDROID_NDK     NDK 根目录（android 目标；r27d 实测）
#   MCRE_NATIVE_REQUIRE_ALL=1          缺任何一个目标 → 失败（CI 用）
#   MCRE_CMAKE_BUILD_DIR               CMake 构建目录根（默认 <repo>/build/cmake-native）
#
# 输出目录名 = NativePlatform.key()（与 CMakeLists.txt 的 MCRE_PLATFORM_KEY 一致）：
#   linux-x64        x86_64 glibc     （x86_64-linux-gnu-g++ 或 x64 宿主 g++）
#   linux-aarch64    aarch64 glibc    （aarch64-linux-gnu-g++ 或 aarch64 宿主 g++）
#   android-aarch64  bionic arm64     （NDK：arm64-v8a）
#   android-arm      bionic armv7     （NDK：armeabi-v7a）
#   windows-x64      mingw-w64 dll    （x86_64-w64-mingw32-g++）
#   （macOS 需要 macOS SDK / osxcross，不在此脚本范围；直接 cmake -S . -B ... 可用）

set -uo pipefail
cd "$(dirname "$0")"

OUT=${1:-"$(cd ../../.. && pwd)/build/native"}
mkdir -p "$OUT"
BUILD_ROOT="${MCRE_CMAKE_BUILD_DIR:-$(cd ../../.. && pwd)/build/cmake-native}"
mkdir -p "$BUILD_ROOT"

FAILED=0
BUILT=()
SKIPPED=()

have_cmd() { command -v "$1" >/dev/null 2>&1; }

if ! have_cmd cmake; then
  echo "❌ 未找到 cmake（需要 CMake >= 3.20）"
  exit 1
fi

# cmake_build <平台键> [额外 cmake 参数...]
cmake_build() {
  local key=$1
  shift
  local bdir="$BUILD_ROOT/$key"
  echo "==> [$key] cmake configure + build"
  if cmake -S . -B "$bdir" -DCMAKE_BUILD_TYPE=Release -DMCRE_NATIVE_OUT="$OUT" "$@" >/dev/null; then
    if cmake --build "$bdir" -j >/dev/null; then
      BUILT+=("$key")
      return 0
    fi
  fi
  echo "❌ [$key] 构建失败（重放输出）："
  cmake -S . -B "$bdir" -DCMAKE_BUILD_TYPE=Release -DMCRE_NATIVE_OUT="$OUT" "$@" 2>&1 | tail -30
  cmake --build "$bdir" -j 2>&1 | tail -40
  FAILED=1
  return 1
}

# ---------- Linux（glibc） ----------
HOST_ARCH=$(uname -m)
if have_cmd x86_64-linux-gnu-g++; then
  cmake_build linux-x64 -DCMAKE_SYSTEM_NAME=Linux -DCMAKE_SYSTEM_PROCESSOR=x86_64 -DCMAKE_CXX_COMPILER=x86_64-linux-gnu-g++
elif [ "$HOST_ARCH" = "x86_64" ] && have_cmd g++; then
  cmake_build linux-x64 -DCMAKE_CXX_COMPILER=g++
else
  SKIPPED+=(linux-x64)
fi

if have_cmd aarch64-linux-gnu-g++; then
  cmake_build linux-aarch64 -DCMAKE_SYSTEM_NAME=Linux -DCMAKE_SYSTEM_PROCESSOR=aarch64 -DCMAKE_CXX_COMPILER=aarch64-linux-gnu-g++
elif [ "$HOST_ARCH" = "aarch64" ] && have_cmd g++; then
  cmake_build linux-aarch64 -DCMAKE_CXX_COMPILER=g++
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

# android_build <平台键> <abi> <triple> <arch>
android_build() {
  local key=$1 abi=$2 triple=$3 arch=$4
  local prebuilt="${NDK:+$NDK/toolchains/llvm/prebuilt/linux-x86_64}"
  if [ -z "$NDK" ] || [ ! -d "$prebuilt/sysroot" ]; then
    echo "跳过 [$key]：未找到 NDK（设 ANDROID_NDK_HOME）"
    SKIPPED+=("$key")
    return 0
  fi
  # ① NDK 自带 prebuilt clang 可执行（x86_64 宿主）→ 标准 NDK toolchain
  if [ -x "$prebuilt/bin/clang++" ] && "$prebuilt/bin/clang++" --version >/dev/null 2>&1 \
      && [ -f "$NDK/build/cmake/android.toolchain.cmake" ]; then
    cmake_build "$key" \
      -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
      -DANDROID_ABI="$abi" \
      -DANDROID_PLATFORM=android-24 \
      -DANDROID_STL=c++_static
    return $?
  fi
  # ② 宿主架构跑不了 prebuilt clang（如 aarch64 宿主）→ 系统 clang++ + NDK sysroot（手动 flags）
  if have_cmd clang++; then
    local clang_ver resdir sysroot
    clang_ver=$(ls "$prebuilt/lib/clang" 2>/dev/null | head -1)
    resdir="$prebuilt/lib/clang/$clang_ver"
    sysroot="$prebuilt/sysroot"
    # -static-libstdc++：静态链接 libc++（Android 设备没有 libc++_shared.so，与旧脚本一致）
    local link_flags="--target=$triple --sysroot=$sysroot -L$resdir/lib/linux/$arch -lunwind -static-libstdc++ -fuse-ld=lld"
    cmake_build "$key" \
      -DCMAKE_SYSTEM_NAME=Linux -DCMAKE_SYSTEM_PROCESSOR="$arch" \
      -DMCRE_PLATFORM_KEY_OVERRIDE="$key" \
      -DCMAKE_CXX_COMPILER=clang++ \
      -DCMAKE_CXX_FLAGS="--target=$triple --sysroot=$sysroot -resource-dir=$resdir --rtlib=compiler-rt" \
      -DCMAKE_EXE_LINKER_FLAGS="$link_flags" \
      -DCMAKE_SHARED_LINKER_FLAGS="$link_flags"
    return $?
  fi
  echo "跳过 [$key]：既没有可用的 NDK clang，也没有系统 clang++"
  SKIPPED+=("$key")
  return 0
}

android_build android-aarch64 arm64-v8a aarch64-linux-android24 aarch64
android_build android-arm armeabi-v7a armv7a-linux-androideabi24 arm

# ---------- Windows（mingw-w64） ----------
MINGW_CC=""
for c in x86_64-w64-mingw32-g++ x86_64-w64-mingw32-g++-posix x86_64-w64-mingw32-g++-win32; do
  if have_cmd "$c"; then MINGW_CC=$c; break; fi
done
if [ -n "$MINGW_CC" ]; then
  cmake_build windows-x64 -DCMAKE_SYSTEM_NAME=Windows -DCMAKE_SYSTEM_PROCESSOR=x86_64 -DCMAKE_CXX_COMPILER="$MINGW_CC"
else
  SKIPPED+=(windows-x64)
fi

# ---------- 汇总 ----------
echo "==== mcre_imgui native build summary (CMake) ===="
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
