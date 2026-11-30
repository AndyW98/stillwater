// Helpers shared by the JNI bridges (the stem engine and checkpoint converter in
// libstillwater_stems.so, the whisper engine in libstillwater_whisper.so); header-only.
#pragma once

#include <jni.h>

#include <exception>
#include <new>
#include <string>

namespace stillwater {

// Throws java.io.IOException(message) unless a Java exception is already pending.
inline void ThrowIo(JNIEnv* env, const std::string& message) {
    if (env->ExceptionCheck()) return;
    jclass cls = env->FindClass("java/io/IOException");
    if (cls != nullptr) env->ThrowNew(cls, message.c_str());
}

// Call from a catch (...) block: turns the C++ exception being handled into an IOException
// whose message starts with `what`. Native exceptions must never cross the JNI boundary.
inline void ThrowCurrentAsIo(JNIEnv* env, const char* what) {
    try {
        throw;
    } catch (const std::bad_alloc&) {
        ThrowIo(env, std::string(what) + ": out of memory");
    } catch (const std::exception& e) {
        ThrowIo(env, std::string(what) + ": " + e.what());
    } catch (...) {
        ThrowIo(env, std::string(what) + ": unknown native error");
    }
}

// Copies a Java string to UTF-8; returns false (with an exception pending) when it can't.
inline bool ToStdString(JNIEnv* env, jstring value, std::string& out) {
    const char* chars = env->GetStringUTFChars(value, nullptr);
    if (chars == nullptr) return false;
    out.assign(chars);
    env->ReleaseStringUTFChars(value, chars);
    return true;
}

}  // namespace stillwater
