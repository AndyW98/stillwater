# Build TTS.cpp and its fork of ggml in a private sub-build. Both revisions are pinned.
include(ExternalProject)
find_package(Git REQUIRED)

set(TTS_PREFIX ${CMAKE_CURRENT_BINARY_DIR}/tts.cpp)
set(TTS_SOURCE ${TTS_PREFIX}/src/tts_cpp)
set(TTS_BUILD ${TTS_PREFIX}/build)
set(TTS_LIBRARIES
    ${TTS_BUILD}/src/libtts.a
    ${TTS_BUILD}/ggml/src/libggml.a
    ${TTS_BUILD}/ggml/src/ggml-cpu/libggml-cpu.a
    ${TTS_BUILD}/ggml/src/libggml-base.a
)

# This ggml commit is the submodule recorded by TTS.cpp at the revision below.
set(TTS_GGML_SOURCE ${TTS_PREFIX}/ggml)
ExternalProject_Add(tts_ggml
    GIT_REPOSITORY https://github.com/mmwillet/ggml.git
    GIT_TAG 70ba16054447fb613d7c4fba76eeaf9ec0bfbeab
    PREFIX ${TTS_PREFIX}/ggml-download
    SOURCE_DIR ${TTS_GGML_SOURCE}
    CONFIGURE_COMMAND ""
    BUILD_COMMAND ""
    INSTALL_COMMAND ""
)

ExternalProject_Add(tts_cpp
    GIT_REPOSITORY https://github.com/mmwillet/TTS.cpp.git
    GIT_TAG c04c77ab7575adf48c8af5a16e3bea179cba7dbb
    GIT_SUBMODULES ""
    DEPENDS tts_ggml
    PATCH_COMMAND ${CMAKE_COMMAND} -E copy_directory ${TTS_GGML_SOURCE} <SOURCE_DIR>/ggml
    COMMAND ${CMAKE_COMMAND} -E env GIT_CEILING_DIRECTORIES=${TTS_PREFIX}/src
        ${GIT_EXECUTABLE} apply ${CMAKE_CURRENT_SOURCE_DIR}/android-kokoro.patch
    PREFIX ${TTS_PREFIX}
    BINARY_DIR ${TTS_BUILD}
    UPDATE_COMMAND ""
    CONFIGURE_COMMAND ${CMAKE_COMMAND} -E env --unset=ESPEAK_INSTALL_DIR
        ${CMAKE_COMMAND} -G Ninja -S <SOURCE_DIR> -B <BINARY_DIR>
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
        -DBUILD_SHARED_LIBS=OFF
        -DTTS_BUILD_EXAMPLES=OFF
        -DTTS_ALL_WARNINGS=OFF
        -DGGML_NATIVE=OFF
        -DGGML_OPENMP=OFF
        -DGGML_CCACHE=OFF
        -DGGML_AVX=OFF
        -DGGML_AVX2=OFF
        -DGGML_BMI2=OFF
        -DGGML_FMA=OFF
        -DGGML_F16C=OFF
    BUILD_COMMAND ${CMAKE_COMMAND} --build <BINARY_DIR> --target tts
    INSTALL_COMMAND ""
    BUILD_BYPRODUCTS ${TTS_LIBRARIES}
)

add_library(stillwater_kokoro SHARED kokoro_engine_jni.cpp)
target_compile_features(stillwater_kokoro PRIVATE cxx_std_20)
add_dependencies(stillwater_kokoro tts_cpp)
target_include_directories(stillwater_kokoro PRIVATE
    ${TTS_SOURCE}/include ${TTS_SOURCE}/src ${TTS_SOURCE}/ggml/include
    ${STILLWATER_CPP_DIR}/jni
)
target_link_libraries(stillwater_kokoro PRIVATE ${TTS_LIBRARIES} log)
target_compile_options(stillwater_kokoro PRIVATE -fvisibility=hidden)
target_link_options(stillwater_kokoro PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL)
