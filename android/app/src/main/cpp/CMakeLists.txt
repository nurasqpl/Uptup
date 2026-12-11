# Native code of the Android app (android/app/build.gradle.kts). Step 1 of the port: the PCSX2 GS (pcsx2gs) as a static library.
# Needs the PCSX2 sources in third_party/psx2_android_ref: scripts/fetch_pcsx2gs.sh.
cmake_minimum_required(VERSION 3.22.1)
project(up_android LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

set(PCSX2_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/third_party/psx2_android_ref")
if(NOT EXISTS "${PCSX2_ROOT}/pcsx2/GS/GS.cpp")
    message(FATAL_ERROR "PCSX2 sources missing in ${PCSX2_ROOT}: run scripts/fetch_pcsx2gs.sh")
endif()
include(pcsx2gs/sources.cmake)

add_library(pcsx2_flags INTERFACE)
target_compile_features(pcsx2_flags INTERFACE cxx_std_20)
target_compile_definitions(pcsx2_flags INTERFACE
    PCSX2_CORE=1
    DISABLE_RECORDING
    VIXL_INCLUDE_TARGET_A64
    IMGUI_USER_CONFIG="pcsx2gs_imconfig.h"
    ENABLE_VULKAN=1
    ENABLE_OPENGL=1
    VK_USE_PLATFORM_ANDROID_KHR=1
)
target_compile_options(pcsx2_flags INTERFACE
    -ffp-contract=fast
    -fno-strict-aliasing
    -Wno-parentheses
    -Wno-missing-braces
    -Wno-unused-variable
    -Wno-sign-compare
)
target_include_directories(pcsx2_flags INTERFACE
    "${CMAKE_CURRENT_SOURCE_DIR}/pcsx2gs/glue"
    "${PCSX2_ROOT}"
    "${PCSX2_ROOT}/pcsx2"
    "${PCSX2_ROOT}/3rdparty/fmt/include"
    "${PCSX2_ROOT}/3rdparty/imgui/include"
    "${PCSX2_ROOT}/3rdparty/fast_float/include"
    "${PCSX2_ROOT}/3rdparty/cpuinfo/include"
    "${PCSX2_ROOT}/3rdparty/vixl/include"
    "${PCSX2_ROOT}/3rdparty/glad/include"
    "${PCSX2_ROOT}/3rdparty/shaderc/include"
    "${PCSX2_ROOT}/3rdparty/include"
    "${PCSX2_ROOT}/3rdparty/vulkan/include"
    "${CMAKE_CURRENT_SOURCE_DIR}/third_party/adrenotools/include"
)

# adrenotools (BSD-2-Clause, third_party/adrenotools): the Adreno driver loader that the Vulkan GS uses
add_subdirectory("${CMAKE_CURRENT_SOURCE_DIR}/third_party/adrenotools" "${CMAKE_CURRENT_BINARY_DIR}/adrenotools" EXCLUDE_FROM_ALL)

# fmt
add_library(pcsx2_fmt STATIC "${PCSX2_ROOT}/3rdparty/fmt/src/format.cc" "${PCSX2_ROOT}/3rdparty/fmt/src/os.cc")
target_link_libraries(pcsx2_fmt PRIVATE pcsx2_flags)

# imgui
add_library(pcsx2_imgui STATIC
    "${PCSX2_ROOT}/3rdparty/imgui/src/imgui.cpp"
    "${PCSX2_ROOT}/3rdparty/imgui/src/imgui_draw.cpp"
    "${PCSX2_ROOT}/3rdparty/imgui/src/imgui_tables.cpp"
    "${PCSX2_ROOT}/3rdparty/imgui/src/imgui_widgets.cpp"
    "${PCSX2_ROOT}/3rdparty/imgui/src/imgui_stdlib.cpp"
)
target_link_libraries(pcsx2_imgui PRIVATE pcsx2_flags)

# cpuinfo and vixl build with their own CMake files
set(CPUINFO_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(CPUINFO_BUILD_UNIT_TESTS OFF CACHE BOOL "" FORCE)
set(CPUINFO_BUILD_MOCK_TESTS OFF CACHE BOOL "" FORCE)
set(CPUINFO_BUILD_BENCHMARKS OFF CACHE BOOL "" FORCE)
set(CPUINFO_BUILD_PKG_CONFIG OFF CACHE BOOL "" FORCE)
set(CPUINFO_LIBRARY_TYPE static CACHE STRING "" FORCE)
add_subdirectory("${PCSX2_ROOT}/3rdparty/cpuinfo" "${CMAKE_CURRENT_BINARY_DIR}/cpuinfo" EXCLUDE_FROM_ALL)
add_subdirectory("${PCSX2_ROOT}/3rdparty/vixl" "${CMAKE_CURRENT_BINARY_DIR}/vixl" EXCLUDE_FROM_ALL)

# glad (GL and EGL loaders)
add_library(pcsx2_glad STATIC "${PCSX2_ROOT}/3rdparty/glad/src/gl.c" "${PCSX2_ROOT}/3rdparty/glad/src/egl.c")
target_link_libraries(pcsx2_glad PRIVATE pcsx2_flags)

# common
set(PCSX2_COMMON_FILES ${PCSX2_COMMON_SOURCES})
list(TRANSFORM PCSX2_COMMON_FILES PREPEND "${PCSX2_ROOT}/common/")
add_library(pcsx2_common STATIC ${PCSX2_COMMON_FILES} "${PCSX2_ROOT}/AndroidDeviceDetection.cpp")
target_link_libraries(pcsx2_common PRIVATE pcsx2_flags cpuinfo)

# GS (Vulkan and OpenGL ES, the software renderer for arm64)
set(PCSX2_GS_FILES ${PCSX2_GS_SOURCES})
list(TRANSFORM PCSX2_GS_FILES PREPEND "${PCSX2_ROOT}/pcsx2/")
add_library(pcsx2_gs STATIC ${PCSX2_GS_FILES})
target_link_libraries(pcsx2_gs PRIVATE pcsx2_flags)
target_link_libraries(pcsx2_gs PUBLIC pcsx2_common pcsx2_fmt pcsx2_imgui cpuinfo vixl pcsx2_glad adrenotools
    "${PCSX2_ROOT}/3rdparty/libs/arm64-v8a/libshaderc.a"
    "${PCSX2_ROOT}/3rdparty/libs/arm64-v8a/libpng16.a"
    android log vulkan EGL GLESv3 z)

# Link probe (not in the APK): shows the symbols the GS needs from its host. Built by the android-native workflow.
# The port's bridge to PCSX2's GS and the host glue, linked into the runtime with PS2_PCSX2GS (the root CMakeLists.txt)
add_library(pcsx2gs_bridge STATIC pcsx2gs/glue/host_glue.cpp pcsx2gs/glue/gs_bridge.cpp)
target_link_libraries(pcsx2gs_bridge PRIVATE pcsx2_flags)
target_link_libraries(pcsx2gs_bridge PUBLIC pcsx2_gs)
add_library(pcsx2gs_probe SHARED pcsx2gs/probe.cpp pcsx2gs/glue/host_glue.cpp pcsx2gs/glue/gs_bridge.cpp)
# --whole-archive: a static library gives only the objects that something references; the probe must pull in all of GS
target_link_libraries(pcsx2gs_probe PRIVATE pcsx2_flags "-Wl,--whole-archive" pcsx2_gs "-Wl,--no-whole-archive")
target_link_options(pcsx2gs_probe PRIVATE -Wl,--no-undefined -Wl,--error-limit=0)
