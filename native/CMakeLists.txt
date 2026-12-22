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

# Builds libFLAC (optionally with libogg) plus the flat Kotlin bridge, merged
# into a single static archive at FLAC_KMP_OUTPUT_DIR/libflac_kmp.a. That
# archive is embedded into the cinterop klib for native targets, linked into
# the JNI shared library, and linked into the standalone wasm module.
cmake_minimum_required(VERSION 3.21)
project(flac-kmp C)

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
if(NOT DEFINED FLAC_KMP_OUTPUT_DIR)
    set(FLAC_KMP_OUTPUT_DIR "${CMAKE_CURRENT_BINARY_DIR}/out")
endif()
if(NOT DEFINED FLAC_KMP_USE_THREAD)
    set(FLAC_KMP_USE_THREAD ON)
endif()
if(NOT DEFINED FLAC_KMP_USE_OGG)
    set(FLAC_KMP_USE_OGG ON)
endif()

if(FLAC_KMP_USE_OGG)
    # libogg must be added before libFLAC: FLAC's CMake notices the existing
    # Ogg::ogg target, enables Ogg FLAC support and links it into libFLAC.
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
# Keep the archive self-contained: no compiler runtime probes such as libssp.
set(WITH_FORTIFY_SOURCE OFF CACHE BOOL "" FORCE)
set(WITH_STACK_PROTECTOR OFF CACHE BOOL "" FORCE)

add_subdirectory("${FLAC_SOURCE_DIR}" flac_build EXCLUDE_FROM_ALL)

add_library(flac_kmp_bridge OBJECT
    "${FLAC_KMP_BRIDGE_DIR}/flac_kmp_bridge.c")
target_include_directories(flac_kmp_bridge PRIVATE
    "${FLAC_SOURCE_DIR}/include"
    "${FLAC_KMP_BRIDGE_DIR}"
)
# libFLAC is compiled statically here; without this Windows headers declare
# every FLAC_API symbol __declspec(dllimport), which the MinGW lld link rejects.
target_compile_definitions(flac_kmp_bridge PRIVATE FLAC__NO_DLL)

set(FLAC_KMP_ARCHIVES "$<TARGET_FILE:FLAC>")
set(FLAC_KMP_MERGE_DEPS
    FLAC
    flac_kmp_bridge
    $<TARGET_FILE:FLAC>
    $<TARGET_OBJECTS:flac_kmp_bridge>
    "${FLAC_KMP_BRIDGE_DIR}/flac_kmp_bridge.c"
    "${FLAC_KMP_BRIDGE_DIR}/flac_kmp_bridge.h"
)
if(TARGET ogg)
    list(APPEND FLAC_KMP_ARCHIVES "$<TARGET_FILE:ogg>")
    list(APPEND FLAC_KMP_MERGE_DEPS ogg $<TARGET_FILE:ogg>)
endif()

add_custom_command(
    OUTPUT "${FLAC_KMP_OUTPUT_DIR}/libflac_kmp.a"
    COMMAND ${CMAKE_COMMAND}
        "-DAR=${CMAKE_AR}"
        "-DOUTPUT=${FLAC_KMP_OUTPUT_DIR}/libflac_kmp.a"
        "-DWORK_DIR=${CMAKE_CURRENT_BINARY_DIR}/archive-merge"
        "-DARCHIVES=${FLAC_KMP_ARCHIVES}"
        "-DOBJECTS=$<TARGET_OBJECTS:flac_kmp_bridge>"
        -P "${CMAKE_CURRENT_SOURCE_DIR}/merge_archives.cmake"
    DEPENDS
        ${FLAC_KMP_MERGE_DEPS}
        "${CMAKE_CURRENT_SOURCE_DIR}/merge_archives.cmake"
    COMMENT "Merging libFLAC, libogg and the Kotlin bridge into libflac_kmp.a"
    VERBATIM
)
add_custom_target(flac_kmp_archive ALL
    DEPENDS "${FLAC_KMP_OUTPUT_DIR}/libflac_kmp.a")
