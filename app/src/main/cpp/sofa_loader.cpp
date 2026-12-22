// Echo Music Plus - JNI bridge to the vendored libmysofa SOFA reader.
//
// A SOFA file is opened once (mysofa_open_data parses the HDF5 container and
// builds the kd-tree). Per-direction lookups only interpolate existing data and
// do not allocate, so they are safe on the audio thread. Closing frees the
// context and the input copy.

#include <jni.h>

#include <cstdlib>

#include "mysofa.h"

namespace {

struct SofaContext {
    MYSOFA_EASY* easy = nullptr;
    // libmysofa keeps references into the HDF5 buffer while the handle lives;
    // the Java byte[] cannot be pinned forever, so keep a native copy instead.
    char* data = nullptr;
    int taps = 0;
};

SofaContext* fromHandle(jlong handle) {
    return reinterpret_cast<SofaContext*>(static_cast<intptr_t>(handle));
}

} // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_dev_novacraft_echoplus_audio_SofaHrtf_nativeOpen(
    JNIEnv* env, jobject /*thiz*/, jbyteArray bytes, jint sampleRate) {
    if (bytes == nullptr || sampleRate <= 0) return 0;
    const jsize length = env->GetArrayLength(bytes);
    if (length <= 0) return 0;

    char* data = static_cast<char*>(std::malloc(static_cast<size_t>(length)));
    if (data == nullptr) return 0;
    env->GetByteArrayRegion(bytes, 0, length, reinterpret_cast<jbyte*>(data));

    int err = MYSOFA_OK;
    int taps = 0;
    MYSOFA_EASY* easy =
        mysofa_open_data(data, static_cast<long>(length), static_cast<float>(sampleRate), &taps, &err);
    if (easy == nullptr || err != MYSOFA_OK) {
        if (easy != nullptr) mysofa_close(easy);
        std::free(data);
        return 0;
    }

    auto* ctx = new SofaContext();
    ctx->easy = easy;
    ctx->data = data;
    ctx->taps = taps;
    return static_cast<jlong>(reinterpret_cast<intptr_t>(ctx));
}

extern "C" JNIEXPORT jint JNICALL
Java_dev_novacraft_echoplus_audio_SofaHrtf_nativeTapCount(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle) {
    SofaContext* ctx = fromHandle(handle);
    return ctx != nullptr ? ctx->taps : 0;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_dev_novacraft_echoplus_audio_SofaHrtf_nativeFilter(
    JNIEnv* env, jobject /*thiz*/, jlong handle, jfloat x, jfloat y, jfloat z,
    jfloatArray outL, jfloatArray outR) {
    SofaContext* ctx = fromHandle(handle);
    if (ctx == nullptr || outL == nullptr || outR == nullptr) return JNI_FALSE;
    if (env->GetArrayLength(outL) < ctx->taps || env->GetArrayLength(outR) < ctx->taps) {
        return JNI_FALSE;
    }

    jfloat* left = env->GetFloatArrayElements(outL, nullptr);
    jfloat* right = env->GetFloatArrayElements(outR, nullptr);
    if (left == nullptr || right == nullptr) {
        if (left != nullptr) env->ReleaseFloatArrayElements(outL, left, JNI_ABORT);
        if (right != nullptr) env->ReleaseFloatArrayElements(outR, right, JNI_ABORT);
        return JNI_FALSE;
    }

    float delayLeft = 0.0f;
    float delayRight = 0.0f;
    mysofa_getfilter_float(ctx->easy, x, y, z, left, right, &delayLeft, &delayRight);

    env->ReleaseFloatArrayElements(outL, left, 0);
    env->ReleaseFloatArrayElements(outR, right, 0);
    return JNI_TRUE;
}

extern "C" JNIEXPORT void JNICALL
Java_dev_novacraft_echoplus_audio_SofaHrtf_nativeClose(
    JNIEnv* /*env*/, jobject /*thiz*/, jlong handle) {
    SofaContext* ctx = fromHandle(handle);
    if (ctx == nullptr) return;
    if (ctx->easy != nullptr) mysofa_close(ctx->easy);
    std::free(ctx->data);
    delete ctx;
}
