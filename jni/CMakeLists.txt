# Copyright (c) 2026 Enaium
#
# Permission is hereby granted, free of charge, to any person obtaining a copy
# of this software and associated documentation files (the "Software"), to deal
# in the Software without restriction, including without limitation the rights
# to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
# copies of the Software, and to permit persons to whom the Software is
# furnished to do so, subject to the following conditions:
#
# The above copyright notice and this permission notice shall be included in all
# copies or substantial portions of the Software.
#
# THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
# IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
# FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
# AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
# LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
# OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
# SOFTWARE.

# Builds the flac_jni shared library for the JVM / Android-JVM targets.
# libFLAC, libogg and the flat bridge are compiled statically into the shared
# library, so the resulting artifact is self-contained.
cmake_minimum_required(VERSION 3.21)
project(flac-kmp-jni C)
set(CMAKE_C_STANDARD 11)
set(CMAKE_C_STANDARD_REQUIRED ON)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(BUILD_TESTING OFF CACHE BOOL "" FORCE)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

if(NOT DEFINED FLAC_SOURCE_DIR)
    get_filename_component(FLAC_SOURCE_DIR
        "${CMAKE_CURRENT_SOURCE_DIR}/../includes/flac" ABSOLUTE)
endif()
if(NOT DEFINED OGG_SOURCE_DIR)
    get_filename_component(OGG_SOURCE_DIR
        "${CMAKE_CURRENT_SOURCE_DIR}/../includes/ogg" ABSOLUTE)
endif()
if(NOT DEFINED FLAC_KMP_BRIDGE_DIR)
    get_filename_component(FLAC_KMP_BRIDGE_DIR
        "${CMAKE_CURRENT_SOURCE_DIR}/../bridge" ABSOLUTE)
endif()
if(NOT DEFINED FLAC_KMP_USE_THREAD)
    set(FLAC_KMP_USE_THREAD ON)
endif()
if(NOT DEFINED FLAC_KMP_USE_OGG)
    set(FLAC_KMP_USE_OGG ON)
endif()

if(FLAC_KMP_USE_OGG)
    set(INSTALL_DOCS OFF CACHE BOOL "" FORCE)
    set(INSTALL_PKG_CONFIG_MODULE OFF CACHE BOOL "" FORCE)
    set(INSTALL_CMAKE_PACKAGE_MODULE OFF CACHE BOOL "" FORCE)
    add_subdirectory("${OGG_SOURCE_DIR}" ogg_build EXCLUDE_FROM_ALL)
endif()

set(BUILD_CXXLIBS OFF CACHE BOOL "" FORCE)
set(BUILD_PROGRAMS OFF CACHE BOOL "" FORCE)
set(BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(BUILD_DOCS OFF CACHE BOOL "" FORCE)
set(BUILD_TESTING OFF CACHE BOOL "" FORCE)
set(INSTALL_MANPAGES OFF CACHE BOOL "" FORCE)
set(INSTALL_PKGCONFIG_MODULES OFF CACHE BOOL "" FORCE)
set(INSTALL_CMAKE_CONFIG_MODULE OFF CACHE BOOL "" FORCE)
set(WITH_OGG ${FLAC_KMP_USE_OGG} CACHE BOOL "" FORCE)
set(ENABLE_MULTITHREADING ${FLAC_KMP_USE_THREAD} CACHE BOOL "" FORCE)
set(WITH_FORTIFY_SOURCE OFF CACHE BOOL "" FORCE)
set(WITH_STACK_PROTECTOR OFF CACHE BOOL "" FORCE)

add_subdirectory("${FLAC_SOURCE_DIR}" flac_build EXCLUDE_FROM_ALL)

add_library(flac_jni SHARED
    flac_jni.c
    "${FLAC_KMP_BRIDGE_DIR}/flac_kmp_bridge.c"
)
set_target_properties(flac_jni PROPERTIES OUTPUT_NAME flac_jni)
target_include_directories(flac_jni PRIVATE
    "${FLAC_SOURCE_DIR}/include"
    "${FLAC_KMP_BRIDGE_DIR}"
)
# libFLAC is linked statically into flac_jni; avoid dllimport declarations on
# Windows (the symbols live in this same shared library).
target_compile_definitions(flac_jni PRIVATE FLAC__NO_DLL)

if(ANDROID_JNI)
    # The NDK sysroot ships jni.h on the default include path; the host
    # JDK's headers are wrong for cross-compilation.
elseif(JNI_INCLUDE_DIR)
    target_include_directories(flac_jni PRIVATE "${JNI_INCLUDE_DIR}")
else()
    find_package(JNI REQUIRED)
    target_include_directories(flac_jni PRIVATE ${JNI_INCLUDE_DIRS})
endif()
if(JNI_INCLUDE_DIR_PLATFORM)
    target_include_directories(flac_jni PRIVATE "${JNI_INCLUDE_DIR_PLATFORM}")
endif()

target_link_libraries(flac_jni PRIVATE FLAC)
if(WIN32)
    set_target_properties(flac_jni PROPERTIES PREFIX "")
endif()
