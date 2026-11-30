# Stillwater's native engines. One JNI library per engine, each with its own pinned ggml linked in
# statically with hidden symbols (-fvisibility=hidden, --exclude-libs,ALL: only the JNI entry points
# are exported), so engines that pin different ggml revisions never share or clash:
#   stems/    libstillwater_stems.so    BSRoformer.cpp + checkpoint converter (part isolation)
#   whisper/  libstillwater_whisper.so  whisper.cpp v1.9.6 with its bundled ggml (speech to text)
#   kokoro/   libstillwater_kokoro.so   TTS.cpp with its patched ggml (read aloud)
#   llama/    libstillwater_llama.so    llama.cpp with its bundled ggml (local chat)
# Always Release (app/build.gradle.kts passes -DCMAKE_BUILD_TYPE=Release); ABIs come from the APK splits.
cmake_minimum_required(VERSION 3.22)
project(stillwater_native LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

set(STILLWATER_CPP_DIR ${CMAKE_CURRENT_SOURCE_DIR})

add_subdirectory(stems)
add_subdirectory(whisper)
add_subdirectory(kokoro)
add_subdirectory(llama)
