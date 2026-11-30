# Speech-to-text engine: whisper.cpp (MIT) at tag v1.9.6 (commit 96ec4d9823e9d0211944172da35f9f29134af990,
# 2026-11-23) with the ggml it bundles, built into libstillwater_whisper.so.
#
# whisper.cpp is built as a separate CMake project (ExternalProject) rather than with FetchContent:
# its bundled ggml defines the same target names (ggml, ggml-base, ggml-cpu) as the stems engine's
# pinned ggml, and one CMake build can't hold both. The sub-build gets the same Android toolchain,
# ABI and platform, builds only the static `whisper` library and its ggml, with hidden visibility;
# the JNI library below links them and exports only its JNI entry points.
include(ExternalProject)

set(WHISPER_GIT_TAG v1.9.6)
set(WHISPER_PREFIX ${CMAKE_CURRENT_BINARY_DIR}/whisper.cpp)
set(WHISPER_SRC ${WHISPER_PREFIX}/src/whisper_cpp)
set(WHISPER_BIN ${WHISPER_PREFIX}/build)

# Same ggml choices as the stems engine: CPU backend only, static, no OpenMP, no -march=native.
set(WHISPER_CPU_ARGS)
if(ANDROID_ABI STREQUAL "arm64-v8a")
    # ARMv8.2-A with dot product, as for the stems engine; WhisperEngine checks HWCAP_ASIMDDP first.
    list(APPEND WHISPER_CPU_ARGS -DGGML_CPU_ARM_ARCH=armv8.2-a+dotprod)
elseif(ANDROID_ABI STREQUAL "x86_64")
    # The Android x86_64 ABI guarantees SSE4.2; nothing newer is assumed.
    list(APPEND WHISPER_CPU_ARGS -DGGML_SSE42=ON -DGGML_AVX=OFF -DGGML_AVX2=OFF -DGGML_BMI2=OFF
         -DGGML_FMA=OFF -DGGML_F16C=OFF -DGGML_AVX512=OFF)
endif()

set(WHISPER_LIBS
    ${WHISPER_BIN}/src/libwhisper.a
    ${WHISPER_BIN}/ggml/src/libggml.a
    ${WHISPER_BIN}/ggml/src/libggml-cpu.a
    ${WHISPER_BIN}/ggml/src/libggml-base.a
)

ExternalProject_Add(whisper_cpp
    GIT_REPOSITORY    https://github.com/ggml-org/whisper.cpp.git
    GIT_TAG           ${WHISPER_GIT_TAG}
    GIT_SHALLOW       ON
    GIT_PROGRESS      OFF
    PREFIX            ${WHISPER_PREFIX}
    SOURCE_DIR        ${WHISPER_SRC}
    BINARY_DIR        ${WHISPER_BIN}
    UPDATE_COMMAND    ""
    CMAKE_ARGS
        -DCMAKE_TOOLCHAIN_FILE=${CMAKE_TOOLCHAIN_FILE}
        -DANDROID_ABI=${ANDROID_ABI}
        -DANDROID_PLATFORM=${ANDROID_PLATFORM}
        -DANDROID_STL=${ANDROID_STL}
        -DANDROID_NDK=${ANDROID_NDK}
        -DCMAKE_MAKE_PROGRAM=${CMAKE_MAKE_PROGRAM}
        -DCMAKE_BUILD_TYPE=Release
        -DCMAKE_POSITION_INDEPENDENT_CODE=ON
        -DCMAKE_C_VISIBILITY_PRESET=hidden
        -DCMAKE_CXX_VISIBILITY_PRESET=hidden
        -DCMAKE_VISIBILITY_INLINES_HIDDEN=ON
        -DBUILD_SHARED_LIBS=OFF
        -DWHISPER_BUILD_TESTS=OFF
        -DWHISPER_BUILD_EXAMPLES=OFF
        -DWHISPER_BUILD_SERVER=OFF
        -DWHISPER_CURL=OFF
        -DWHISPER_SDL2=OFF
        -DWHISPER_ALL_WARNINGS=OFF
        -DGGML_STATIC=ON
        -DGGML_BACKEND_DL=OFF
        -DGGML_CPU=ON
        -DGGML_OPENMP=OFF
        -DGGML_NATIVE=OFF
        -DGGML_CCACHE=OFF
        -DGGML_BUILD_TESTS=OFF
        -DGGML_BUILD_EXAMPLES=OFF
        -DGGML_CUDA=OFF
        -DGGML_VULKAN=OFF
        -DGGML_METAL=OFF
        -DGGML_OPENCL=OFF
        -DGGML_BLAS=OFF
        -DGGML_ALL_WARNINGS=OFF
        ${WHISPER_CPU_ARGS}
    BUILD_COMMAND     ${CMAKE_COMMAND} --build <BINARY_DIR> --target whisper
    INSTALL_COMMAND   ""
    BUILD_BYPRODUCTS  ${WHISPER_LIBS}
)

add_library(stillwater_whisper SHARED ${STILLWATER_CPP_DIR}/whisper/whisper_engine_jni.cpp)
add_dependencies(stillwater_whisper whisper_cpp)
# The sub-build's headers exist only after it has been fetched, so they are plain include paths
# (an imported target would check that they exist at configure time).
target_include_directories(stillwater_whisper PRIVATE
    ${WHISPER_SRC}/include
    ${WHISPER_SRC}/ggml/include
    ${STILLWATER_CPP_DIR}/jni
)
target_link_libraries(stillwater_whisper PRIVATE ${WHISPER_LIBS} log)
target_compile_options(stillwater_whisper PRIVATE -fvisibility=hidden)
target_link_options(stillwater_whisper PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL)
