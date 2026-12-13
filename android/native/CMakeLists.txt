# SPDX-License-Identifier: MIT
cmake_minimum_required(VERSION 3.22)
project(hnr_runtime LANGUAGES CXX)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
add_library(hnr_runtime SHARED bridge.cpp runtime.cpp hipc.cpp relocate.cpp graphics.cpp graphics_vulkan.cpp media.cpp storage.cpp)
target_link_libraries(hnr_runtime PRIVATE vulkan)
if(HNR_UNICORN_ROOT)
    add_library(hnr_unicorn SHARED IMPORTED)
    set_target_properties(hnr_unicorn PROPERTIES
        IMPORTED_LOCATION "${HNR_UNICORN_ROOT}/engine-${ANDROID_ABI}/libunicorn.so")
    target_include_directories(hnr_runtime PRIVATE "${HNR_UNICORN_ROOT}/unicorn-2.1.4/include")
    target_compile_definitions(hnr_runtime PRIVATE HNR_ENABLE_COMPAT_CPU)
    find_program(HNR_GLSLC glslc PATHS "${CMAKE_ANDROID_NDK}/shader-tools/windows-x86_64"
        "${CMAKE_ANDROID_NDK}/shader-tools/linux-x86_64" "${CMAKE_ANDROID_NDK}/shader-tools/darwin-x86_64" REQUIRED)
    add_custom_command(OUTPUT surface.inc
        COMMAND "${HNR_GLSLC}" -O -mfmt=c "${CMAKE_CURRENT_SOURCE_DIR}/surface.comp" -o surface.inc
        DEPENDS surface.comp VERBATIM)
    target_include_directories(hnr_runtime PRIVATE "${CMAKE_CURRENT_BINARY_DIR}")
    foreach(shader retail.vert retail.frag)
        add_custom_command(OUTPUT ${shader}.inc
            COMMAND "${HNR_GLSLC}" -O -mfmt=c "${CMAKE_CURRENT_SOURCE_DIR}/${shader}" -o ${shader}.inc
            DEPENDS ${shader} VERBATIM)
        target_sources(hnr_runtime PRIVATE "${CMAKE_CURRENT_BINARY_DIR}/${shader}.inc")
    endforeach()
    target_sources(hnr_runtime PRIVATE compat_cpu.cpp retail.cpp phone.cpp retail_vulkan.cpp nvn_resources.cpp nsz.cpp nvn.cpp "${CMAKE_CURRENT_BINARY_DIR}/surface.inc")
    target_include_directories(hnr_runtime PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/../../work/021")
    target_link_libraries(hnr_runtime PRIVATE android dl log)
    target_link_libraries(hnr_runtime PRIVATE hnr_unicorn)
    if(ANDROID_ABI STREQUAL "arm64-v8a")
        include(SpirvTools.cmake)
        target_sources(hnr_runtime PRIVATE spirv_mobile.cpp)
        target_link_libraries(hnr_runtime PRIVATE hnr_spirv_opt)
    endif()
endif()
target_compile_options(hnr_runtime PRIVATE -Wall -Wextra -Werror -fvisibility=hidden)
