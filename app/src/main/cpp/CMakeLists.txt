# Native part-isolation engine: BSRoformer.cpp (vendored, patched) on ggml's CPU backend.
# One shared JNI library, libstillwater_stems.so, with ggml and the engine linked in statically.
cmake_minimum_required(VERSION 3.22)
project(stillwater_stems LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

include(FetchContent)

# ---- ggml (MIT), pinned ---------------------------------------------------------------------
# CPU backend only, static, no OpenMP (Android's libomp would have to be packaged; ggml's own
# thread pool is used instead), no tests/examples, no host-specific (-march=native) code.
set(GGML_STATIC         ON  CACHE BOOL "" FORCE)
set(BUILD_SHARED_LIBS   OFF CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL     OFF CACHE BOOL "" FORCE)
set(GGML_CPU            ON  CACHE BOOL "" FORCE)
set(GGML_OPENMP         OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE         OFF CACHE BOOL "" FORCE)
set(GGML_CCACHE         OFF CACHE BOOL "" FORCE)
set(GGML_BUILD_TESTS    OFF CACHE BOOL "" FORCE)
set(GGML_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(GGML_CUDA           OFF CACHE BOOL "" FORCE)
set(GGML_VULKAN         OFF CACHE BOOL "" FORCE)
set(GGML_METAL          OFF CACHE BOOL "" FORCE)
set(GGML_OPENCL         OFF CACHE BOOL "" FORCE)
set(GGML_BLAS           OFF CACHE BOOL "" FORCE)
set(GGML_ALL_WARNINGS   OFF CACHE BOOL "" FORCE)

if(ANDROID_ABI STREQUAL "arm64-v8a")
    # ARMv8.2-A with the dot-product extension (every 64-bit phone core since Cortex-A55/A75).
    # StemEngine checks HWCAP_ASIMDDP at run time before any ggml code runs.
    set(GGML_CPU_ARM_ARCH "armv8.2-a+dotprod" CACHE STRING "" FORCE)
elseif(ANDROID_ABI STREQUAL "armeabi-v7a")
    # The NDK's armv7-a baseline with NEON; no extra flags. StemEngine checks HWCAP_NEON.
elseif(ANDROID_ABI STREQUAL "x86_64")
    # The Android x86_64 ABI guarantees SSE4.2 (and POPCNT); nothing newer is assumed.
    set(GGML_SSE42 ON  CACHE BOOL "" FORCE)
    set(GGML_AVX   OFF CACHE BOOL "" FORCE)
    set(GGML_AVX2  OFF CACHE BOOL "" FORCE)
    set(GGML_BMI2  OFF CACHE BOOL "" FORCE)
    set(GGML_FMA   OFF CACHE BOOL "" FORCE)
    set(GGML_F16C  OFF CACHE BOOL "" FORCE)
endif()

FetchContent_Declare(
    ggml
    GIT_REPOSITORY https://github.com/ggml-org/ggml.git
    GIT_TAG        bb877c0c51f38c52ee2d5e41d58e3d0c20f3fed4
)
FetchContent_MakeAvailable(ggml)

# ---- BSRoformer.cpp (MIT), vendored at a7b9625, see bsroformer/PATCHES.md -------------------
# Only the engine: model, inference and the helpers inference.cpp includes. No CLI, tests,
# dr_libs or audio.cpp. USE_OPENMP is left undefined, so its OpenMP pragmas compile away.
set(BSR_DIR ${CMAKE_CURRENT_SOURCE_DIR}/bsroformer)
add_library(bs_roformer STATIC
    ${BSR_DIR}/src/model.cpp
    ${BSR_DIR}/src/inference.cpp
    ${BSR_DIR}/src/utils.cpp
)
target_include_directories(bs_roformer PUBLIC ${BSR_DIR}/include PRIVATE ${BSR_DIR}/src)
target_link_libraries(bs_roformer PUBLIC ggml ggml-cpu)

# ---- Checkpoint converter (PyTorch .ckpt -> q8_0 GGUF, ggml's gguf writer) -----------------
# Pure C++ on ggml; scripts/ckpt-to-gguf/ builds the same sources on the host to check them
# against BSRoformer.cpp's Python converter.
set(CONVERT_DIR ${CMAKE_CURRENT_SOURCE_DIR}/convert)
add_library(stillwater_convert STATIC
    ${CONVERT_DIR}/torch_checkpoint.cpp
    ${CONVERT_DIR}/bs_roformer_gguf.cpp
)
target_include_directories(stillwater_convert PUBLIC ${CONVERT_DIR})
target_link_libraries(stillwater_convert PUBLIC ggml)

# ---- JNI library ----------------------------------------------------------------------------
# One bridge source per Kotlin class.
set(STILLWATER_JNI_SOURCES
    ${CMAKE_CURRENT_SOURCE_DIR}/jni/stem_engine_jni.cpp
    ${CMAKE_CURRENT_SOURCE_DIR}/jni/checkpoint_converter_jni.cpp
)
add_library(stillwater_stems SHARED ${STILLWATER_JNI_SOURCES})
target_include_directories(stillwater_stems PRIVATE ${BSR_DIR}/include ${CMAKE_CURRENT_SOURCE_DIR}/jni)
target_link_libraries(stillwater_stems PRIVATE bs_roformer stillwater_convert ggml log)
# Keep only the JNI entry points exported, and drop unused code.
target_compile_options(stillwater_stems PRIVATE -fvisibility=hidden)
target_link_options(stillwater_stems PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL)
