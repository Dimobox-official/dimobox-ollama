cmake_minimum_required(VERSION 3.22.1)
project(dimobox_llama CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_MTMD ON CACHE BOOL "" FORCE)

add_subdirectory(${CMAKE_CURRENT_SOURCE_DIR}/../../../../llama-cpp-src ${CMAKE_BINARY_DIR}/llama.cpp)

add_library(dimobox_llama SHARED dimobox-llama.cpp)
target_include_directories(dimobox_llama PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/../../../../llama-cpp-src/include)
target_include_directories(dimobox_llama PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/../../../../llama-cpp-src/tools/mtmd)
target_link_libraries(dimobox_llama llama mtmd android log)
