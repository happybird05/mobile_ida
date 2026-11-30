cmake_minimum_required(VERSION 3.22.1)
project(mobileasm LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

# ---------------------------------------------------------------------------
# Capstone (git submodule, pinned to a release tag) built as a static library
# with only the architectures an ELF disassembler on Android is likely to need.
# ---------------------------------------------------------------------------
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(BUILD_STATIC_LIBS ON CACHE BOOL "" FORCE)
set(CAPSTONE_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(CAPSTONE_BUILD_CSTOOL OFF CACHE BOOL "" FORCE)
set(CAPSTONE_BUILD_CSTEST OFF CACHE BOOL "" FORCE)
set(CAPSTONE_INSTALL OFF CACHE BOOL "" FORCE)
set(CAPSTONE_ARCHITECTURE_DEFAULT OFF CACHE BOOL "" FORCE)
foreach(arch ARM ARM64 MIPS PPC RISCV X86)
    set(CAPSTONE_${arch}_SUPPORT ON CACHE BOOL "" FORCE)
endforeach()

add_subdirectory(third_party/capstone capstone-build EXCLUDE_FROM_ALL)

# ---------------------------------------------------------------------------
# JNI bridge
# ---------------------------------------------------------------------------
add_library(mobileasm SHARED mobileasm.cpp)
target_link_libraries(mobileasm PRIVATE capstone_static)

# Android 15+ devices may use 16 KB pages.
target_link_options(mobileasm PRIVATE -Wl,-z,max-page-size=16384)
