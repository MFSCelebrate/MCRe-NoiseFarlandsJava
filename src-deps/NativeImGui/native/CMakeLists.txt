cmake_minimum_required(VERSION 3.20)
project(mcre_imgui CXX)

# 🔧 MCRe：Dear ImGui 薄封装（mcre_imgui）多平台构建（CMake）
#
# 输出布局与 Java 侧 NativePlatform.key() 对齐：
#   <MCRE_NATIVE_OUT>/<平台键>/<库文件>     （默认 MCRE_NATIVE_OUT = <repo>/build/native）
#   linux-x64 / linux-aarch64  -> libmcre_imgui.so
#   android-aarch64 / android-arm -> libmcre_imgui.so
#   windows-x64 -> mcre_imgui.dll
#   macos-aarch64 / macos-x64 -> libmcre_imgui.dylib
#
# 用法（通常由 build_all.sh 驱动；也可单独调用）：
#   Linux 本机:     cmake -S . -B build/linux && cmake --build build/linux
#   Android (NDK):  cmake -S . -B build/android-aarch64 \
#                     -DCMAKE_TOOLCHAIN_FILE=$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake \
#                     -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-24
#   Windows 交叉:   cmake -S . -B build/windows-x64 -DCMAKE_SYSTEM_NAME=Windows \
#                     -DCMAKE_CXX_COMPILER=x86_64-w64-mingw32-g++
#
# Vulkan 后端（imgui_impl_vulkan）：探测到 vulkan/vulkan.h 且能链接 libvulkan 才编（MCRE_IMGUI_WITH_VULKAN=1）。

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

# ── 平台键（与 Java NativePlatform.key() 一致） ──
if(ANDROID)
    if(ANDROID_ABI STREQUAL "arm64-v8a")
        set(MCRE_PLATFORM_KEY android-aarch64)
    elseif(ANDROID_ABI STREQUAL "armeabi-v7a")
        set(MCRE_PLATFORM_KEY android-arm)
    else()
        set(MCRE_PLATFORM_KEY android-${ANDROID_ABI})
    endif()
elseif(WIN32)
    set(MCRE_PLATFORM_KEY windows-x64)
elseif(APPLE)
    if(CMAKE_SYSTEM_PROCESSOR MATCHES "arm64|aarch64")
        set(MCRE_PLATFORM_KEY macos-aarch64)
    else()
        set(MCRE_PLATFORM_KEY macos-x64)
    endif()
elseif(UNIX)
    if(CMAKE_SYSTEM_PROCESSOR MATCHES "aarch64|arm64")
        set(MCRE_PLATFORM_KEY linux-aarch64)
    else()
        set(MCRE_PLATFORM_KEY linux-x64)
    endif()
else()
    set(MCRE_PLATFORM_KEY unknown)
endif()
# 手动 flags 的交叉构建（如 aarch64 宿主 + clang++ --target=android）CMAKE_SYSTEM_NAME 仍是 Linux，
# 平台键会判错 → 允许外部显式覆盖（build_all.sh 的 android 手动路径传 android-*）
if(DEFINED MCRE_PLATFORM_KEY_OVERRIDE AND NOT "${MCRE_PLATFORM_KEY_OVERRIDE}" STREQUAL "")
    set(MCRE_PLATFORM_KEY "${MCRE_PLATFORM_KEY_OVERRIDE}")
endif()

if(NOT DEFINED MCRE_NATIVE_OUT)
    get_filename_component(MCRE_NATIVE_OUT "${CMAKE_CURRENT_SOURCE_DIR}/../../../build/native" ABSOLUTE)
endif()
set(MCRE_OUT_DIR "${MCRE_NATIVE_OUT}/${MCRE_PLATFORM_KEY}")
message(STATUS "mcre_imgui: platform=${MCRE_PLATFORM_KEY} out=${MCRE_OUT_DIR}")

# ── Vulkan 探测（头存在 + 可链接 libvulkan 才启用 imgui_impl_vulkan） ──
include(CheckIncludeFileCXX)
check_include_file_cxx(vulkan/vulkan.h MCRE_HAVE_VULKAN_HEADER)
set(MCRE_WITH_VULKAN 0)
if(MCRE_HAVE_VULKAN_HEADER)
    include(CheckCXXSourceCompiles)
    set(CMAKE_REQUIRED_LIBRARIES vulkan)
    check_cxx_source_compiles("#include <vulkan/vulkan.h>\nint main(){ VkInstance i = VK_NULL_HANDLE; (void)i; return 0; }" MCRE_VULKAN_LINKS)
    unset(CMAKE_REQUIRED_LIBRARIES)
    if(MCRE_VULKAN_LINKS)
        set(MCRE_WITH_VULKAN 1)
    endif()
endif()
message(STATUS "mcre_imgui: vulkan=${MCRE_WITH_VULKAN}")

# ── 源文件 ──
set(MCRE_SOURCES
    mcre_imgui.cpp
    imgui/imgui.cpp
    imgui/imgui_draw.cpp
    imgui/imgui_tables.cpp
    imgui/imgui_widgets.cpp
    imgui/imgui_demo.cpp
    imgui/backends/imgui_impl_opengl3.cpp
)
if(MCRE_WITH_VULKAN)
    list(APPEND MCRE_SOURCES imgui/backends/imgui_impl_vulkan.cpp)
endif()

add_library(mcre_imgui SHARED ${MCRE_SOURCES})
target_include_directories(mcre_imgui PRIVATE imgui imgui/backends)
if(MCRE_WITH_VULKAN)
    target_compile_definitions(mcre_imgui PRIVATE MCRE_IMGUI_WITH_VULKAN=1)
    target_link_libraries(mcre_imgui PRIVATE vulkan)
endif()
if(WIN32 AND CMAKE_CXX_COMPILER_ID STREQUAL "GNU")
    # mingw：静态链接 libgcc/libstdc++（DLL 不依赖 libgcc_s_seh-1.dll / libstdc++-6.dll）
    target_link_options(mcre_imgui PRIVATE -static-libgcc -static-libstdc++)
endif()

set_target_properties(mcre_imgui PROPERTIES
    OUTPUT_NAME "mcre_imgui"
    LIBRARY_OUTPUT_DIRECTORY "${MCRE_OUT_DIR}"
    LIBRARY_OUTPUT_DIRECTORY_DEBUG "${MCRE_OUT_DIR}"
    LIBRARY_OUTPUT_DIRECTORY_RELEASE "${MCRE_OUT_DIR}"
    RUNTIME_OUTPUT_DIRECTORY "${MCRE_OUT_DIR}"
    RUNTIME_OUTPUT_DIRECTORY_DEBUG "${MCRE_OUT_DIR}"
    RUNTIME_OUTPUT_DIRECTORY_RELEASE "${MCRE_OUT_DIR}"
)
if(WIN32)
    # Windows 库名 mcre_imgui.dll（无 lib 前缀，与 NativePlatform 一致）
    set_target_properties(mcre_imgui PROPERTIES PREFIX "")
endif()
