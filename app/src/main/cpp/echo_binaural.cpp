// Echo Music Plus - native binaural FIR convolver.
//
// Direct-form FIR convolution for the measured-HRTF left/right ear filters.
// All state is allocated once in nativeCreate(); nativeProcess() performs no
// allocation, no locking and no I/O, so it is safe on the audio thread.
//
// The ring buffer length is a power of two (the wrap mask), independent of the
// tap count, so non power-of-two measured filters are handled correctly.

#include <jni.h>

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <vector>

namespace {

struct BinauralContext {
    std::vector<float> tapsL;
    std::vector<float> tapsR;
    std::vector<float> ringL;
    std::vector<float> ringR;
    uint32_t mask = 0;
    uint32_t writeIndex = 0;
};

inline uint32_t nextPow2(uint32_t v) {
    uint32_t p = 1;
    while (p < v) p <<= 1;
    return p;
}

float convolve(const float* taps, size_t tapCount, const float* ring, uint32_t mask, uint32_t writeIndex) {
    float acc = 0.0f;
    for (size_t i = 0; i < tapCount; ++i) {
        acc += taps[i] * ring[(writeIndex - static_cast<uint32_t>(i)) & mask];
    }
    return acc;
}

void copyArray(JNIEnv* env, jfloatArray src, std::vector<float>& dst) {
    const jsize n = env->GetArrayLength(src);
    dst.resize(static_cast<size_t>(n));
    env->GetFloatArrayRegion(src, 0, n, dst.data());
}

BinauralContext* fromHandle(jlong handle) {
    return reinterpret_cast<BinauralContext*>(static_cast<intptr_t>(handle));
}

} // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_dev_novacraft_echoplus_audio_NativeBinaural_nativeCreate(JNIEnv* env, jobject /*thiz*/, jfloatArray tapsL, jfloatArray tapsR) {
    if (tapsL == nullptr || tapsR == nullptr) return 0;
    auto* ctx = new BinauralContext();
    copyArray(env, tapsL, ctx->tapsL);
    copyArray(env, tapsR, ctx->tapsR);
    const size_t maxTaps = std::max(ctx->tapsL.size(), ctx->tapsR.size());
    const uint32_t ringSize = nextPow2(static_cast<uint32_t>(maxTaps) + 1u);
    ctx->ringL.assign(ringSize, 0.0f);
    ctx->ringR.assign(ringSize, 0.0f);
    ctx->mask = ringSize - 1u;
    ctx->writeIndex = 0;
    return static_cast<jlong>(reinterpret_cast<intptr_t>(ctx));
}

extern "C" JNIEXPORT jboolean JNICALL
Java_dev_novacraft_echoplus_audio_NativeBinaural_nativeSetTaps(
    JNIEnv* env, jobject /*thiz*/, jlong handle, jfloatArray tapsL, jfloatArray tapsR) {
    BinauralContext* ctx = fromHandle(handle);
    if (ctx == nullptr || tapsL == nullptr || tapsR == nullptr) return JNI_FALSE;
    copyArray(env, tapsL, ctx->tapsL);
    copyArray(env, tapsR, ctx->tapsR);
    const size_t maxTaps = std::max(ctx->tapsL.size(), ctx->tapsR.size());
    const uint32_t needed = nextPow2(static_cast<uint32_t>(maxTaps) + 1u);
    if (needed > ctx->ringL.size()) {
        // Longer filters need a bigger history; the old tail cannot be reused.
        ctx->ringL.assign(needed, 0.0f);
        ctx->ringR.assign(needed, 0.0f);
        ctx->mask = needed - 1u;
        ctx->writeIndex = 0;
    }
    return JNI_TRUE;
}

extern "C" JNIEXPORT void JNICALL
Java_dev_novacraft_echoplus_audio_NativeBinaural_nativeProcess(
    JNIEnv* env, jobject /*thiz*/, jlong handle, jfloatArray inL, jfloatArray inR,
    jfloatArray outL, jfloatArray outR, jint frames) {
    BinauralContext* ctx = fromHandle(handle);
    if (ctx == nullptr || frames <= 0) return;

    jfloat* pInL = env->GetFloatArrayElements(inL, nullptr);
    jfloat* pInR = env->GetFloatArrayElements(inR, nullptr);
    jfloat* pOutL = env->GetFloatArrayElements(outL, nullptr);
    jfloat* pOutR = env->GetFloatArrayElements(outR, nullptr);
    if (pInL == nullptr || pInR == nullptr || pOutL == nullptr || pOutR == nullptr) {
        if (pInL) env->ReleaseFloatArrayElements(inL, pInL, JNI_ABORT);
        if (pInR) env->ReleaseFloatArrayElements(inR, pInR, JNI_ABORT);
        if (pOutL) env->ReleaseFloatArrayElements(outL, pOutL, JNI_ABORT);
        if (pOutR) env->ReleaseFloatArrayElements(outR, pOutR, JNI_ABORT);
        return;
    }

    const uint32_t mask = ctx->mask;
    uint32_t w = ctx->writeIndex;
    for (jint f = 0; f < frames; ++f) {
        ctx->ringL[w & mask] = pInL[f];
        ctx->ringR[w & mask] = pInR[f];
        const float l = convolve(ctx->tapsL.data(), ctx->tapsL.size(), ctx->ringL.data(), mask, w);
        const float r = convolve(ctx->tapsR.data(), ctx->tapsR.size(), ctx->ringR.data(), mask, w);
        pOutL[f] = std::fmax(-1.0f, std::fmin(1.0f, l));
        pOutR[f] = std::fmax(-1.0f, std::fmin(1.0f, r));
        ++w;
    }
    ctx->writeIndex = w;

    env->ReleaseFloatArrayElements(inL, pInL, JNI_ABORT);
    env->ReleaseFloatArrayElements(inR, pInR, JNI_ABORT);
    env->ReleaseFloatArrayElements(outL, pOutL, 0);
    env->ReleaseFloatArrayElements(outR, pOutR, 0);
}

extern "C" JNIEXPORT void JNICALL
Java_dev_novacraft_echoplus_audio_NativeBinaural_nativeDestroy(JNIEnv* /*env*/, jobject /*thiz*/, jlong handle) {
    delete fromHandle(handle);
}
