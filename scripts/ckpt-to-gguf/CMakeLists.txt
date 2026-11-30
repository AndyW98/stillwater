# Host (Linux/macOS) build of the app's checkpoint converter, for checking it against the
# Python reference; see run.sh. Uses the same pinned ggml as app/src/main/cpp/stems/CMakeLists.txt.
cmake_minimum_required(VERSION 3.22)
project(ckpt_to_gguf LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
if(NOT CMAKE_BUILD_TYPE)
    set(CMAKE_BUILD_TYPE Release)
endif()

include(FetchContent)
set(GGML_STATIC         ON  CACHE BOOL "" FORCE)
set(BUILD_SHARED_LIBS   OFF CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL     OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP         OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE         OFF CACHE BOOL "" FORCE)
set(GGML_BUILD_TESTS    OFF CACHE BOOL "" FORCE)
set(GGML_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
FetchContent_Declare(
    ggml
    GIT_REPOSITORY https://github.com/ggml-org/ggml.git
    GIT_TAG        bb877c0c51f38c52ee2d5e41d58e3d0c20f3fed4
)
FetchContent_MakeAvailable(ggml)

set(CONVERT_DIR ${CMAKE_CURRENT_SOURCE_DIR}/../../app/src/main/cpp/convert)
add_executable(ckpt_to_gguf
    main.cpp
    ${CONVERT_DIR}/torch_checkpoint.cpp
    ${CONVERT_DIR}/bs_roformer_gguf.cpp
)
target_include_directories(ckpt_to_gguf PRIVATE ${CONVERT_DIR})
target_link_libraries(ckpt_to_gguf PRIVATE ggml)
