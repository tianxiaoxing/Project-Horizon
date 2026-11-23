# SPDX-License-Identifier: MIT
cmake_minimum_required(VERSION 3.22)
project(hnr_runtime LANGUAGES CXX)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
add_library(hnr_runtime SHARED bridge.cpp runtime.cpp hipc.cpp relocate.cpp graphics.cpp graphics_vulkan.cpp media.cpp storage.cpp)
target_link_libraries(hnr_runtime PRIVATE vulkan)
target_compile_options(hnr_runtime PRIVATE -Wall -Wextra -Werror -fvisibility=hidden)
