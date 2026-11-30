# llama.cpp has its own ggml version and builds separately from the other engines.
include(ExternalProject)

set(LLAMA_PREFIX ${CMAKE_CURRENT_BINARY_DIR}/llama.cpp)
set(LLAMA_SOURCE ${LLAMA_PREFIX}/src/llama_cpp)
set(LLAMA_BUILD ${LLAMA_PREFIX}/build)
set(LLAMA_LIBRARIES
    ${LLAMA_BUILD}/common/libllama-common.a
    ${LLAMA_BUILD}/common/libllama-common-base.a
    ${LLAMA_BUILD}/vendor/cpp-httplib/libcpp-httplib.a
    ${LLAMA_BUILD}/src/libllama.a
    ${LLAMA_BUILD}/ggml/src/libggml.a
    ${LLAMA_BUILD}/ggml/src/libggml-cpu.a
    ${LLAMA_BUILD}/ggml/src/libggml-base.a
)

set(LLAMA_ABI_ARGS)
if(ANDROID_ABI STREQUAL "armeabi-v7a")
    # The optional llamafile kernels use FP16 NEON instructions outside the armv7 baseline.
    list(APPEND LLAMA_ABI_ARGS -DGGML_LLAMAFILE=OFF)
endif()

ExternalProject_Add(llama_cpp
    URL https://codeload.github.com/ggml-org/llama.cpp/tar.gz/refs/tags/v1.1.0
    URL_HASH SHA256=370603b8d973f4c02cd68ff2b815859c0f71878a57075cf2758015ceb7fc7990
    DOWNLOAD_EXTRACT_TIMESTAMP TRUE
    TLS_VERIFY ON
    PREFIX ${LLAMA_PREFIX}
    BINARY_DIR ${LLAMA_BUILD}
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
        -DLLAMA_BUILD_COMMON=ON
        -DLLAMA_BUILD_TESTS=OFF
        -DLLAMA_BUILD_TOOLS=OFF
        -DLLAMA_BUILD_EXAMPLES=OFF
        -DLLAMA_BUILD_SERVER=OFF
        -DLLAMA_BUILD_APP=OFF
        -DLLAMA_BUILD_UI=OFF
        -DLLAMA_BUILD_MTMD=OFF
        -DLLAMA_OPENSSL=OFF
        -DLLAMA_SUBPROCESS=OFF
        -DLLAMA_ALL_WARNINGS=OFF
        -DGGML_STATIC=ON
        -DGGML_BACKEND_DL=OFF
        -DGGML_OPENMP=OFF
        -DGGML_NATIVE=OFF
        -DGGML_CCACHE=OFF
        -DGGML_AVX=OFF
        -DGGML_AVX2=OFF
        -DGGML_BMI2=OFF
        -DGGML_FMA=OFF
        -DGGML_F16C=OFF
        ${LLAMA_ABI_ARGS}
    BUILD_COMMAND ${CMAKE_COMMAND} --build <BINARY_DIR> --target llama-common
    INSTALL_COMMAND ""
    BUILD_BYPRODUCTS ${LLAMA_LIBRARIES}
)

add_library(stillwater_llama SHARED llama_engine_jni.cpp)
add_dependencies(stillwater_llama llama_cpp)
target_include_directories(stillwater_llama PRIVATE
    ${LLAMA_SOURCE}/include ${LLAMA_SOURCE}/common ${LLAMA_SOURCE}/ggml/include
    ${LLAMA_SOURCE}/vendor ${STILLWATER_CPP_DIR}/jni
)
target_link_libraries(stillwater_llama PRIVATE ${LLAMA_LIBRARIES} log)
target_compile_options(stillwater_llama PRIVATE -fvisibility=hidden)
target_link_options(stillwater_llama PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL)
