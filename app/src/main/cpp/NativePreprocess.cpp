#include <jni.h>
#include <cstring>
#include <stdexcept>
#include "PitchProcessor.h"

namespace {
void validate(int rate, double speed, double semitones) {
    if (rate < 8000 || rate > 192000 || !std::isfinite(speed) || speed < .5 || speed > 2 ||
        !std::isfinite(semitones) || std::abs(semitones) > 12) throw std::invalid_argument("Invalid pitch parameters");
}
std::array<std::vector<float>, 2> readPcm(JNIEnv* env, jbyteArray data, int bpf, int channels, bool floating, int64_t frames) {
    if (!data || channels < 1 || channels > 8 || bpf != channels*(floating ? 4 : 2) ||
        frames < 0 || frames > env->GetArrayLength(data)/bpf) throw std::invalid_argument("Invalid PCM input");
    std::vector<jbyte> bytes(frames*bpf);
    env->GetByteArrayRegion(data, 0, int(bytes.size()), bytes.data());
    std::array<std::vector<float>, 2> pcm;
    for (auto& channel : pcm) channel.resize(frames);
    for (int64_t frame = 0; frame < frames; ++frame) {
        for (int channel = 0; channel < 2; ++channel) {
            const auto* sample = bytes.data() + frame*bpf + std::min(channel, channels - 1)*(floating ? 4 : 2);
            float value;
            if (floating) std::memcpy(&value, sample, 4);
            else { int16_t integer; std::memcpy(&integer, sample, 2); value = integer/32768.f; }
            pcm[channel][frame] = std::isfinite(value) ? value : 0.f;
        }
    }
    return pcm;
}
jbyteArray array(JNIEnv* env, const std::vector<int16_t>& pcm) {
    if (pcm.size() > INT32_MAX/2) throw std::invalid_argument("PCM output too large");
    auto result = env->NewByteArray(int(pcm.size()*2));
    if (result) env->SetByteArrayRegion(result, 0, int(pcm.size()*2), reinterpret_cast<const jbyte*>(pcm.data()));
    return result;
}
void fail(JNIEnv* env, const std::exception& error) {
    env->ThrowNew(env->FindClass("java/lang/IllegalArgumentException"), error.what());
}
}

extern "C" JNIEXPORT jlong JNICALL Java_com_j5i_spatial8d_NativePreprocess_create(JNIEnv* env, jclass, jint rate, jdouble speed, jdouble semitones, jboolean tape) {
    try { validate(rate, speed, semitones); return reinterpret_cast<jlong>(new PitchProcessor(rate, speed, semitones, tape)); }
    catch (const std::exception& error) { fail(env, error); return 0; }
}
extern "C" JNIEXPORT jbyteArray JNICALL Java_com_j5i_spatial8d_NativePreprocess_process(JNIEnv* env, jclass, jlong handle, jbyteArray data, jint bpf, jint channels, jboolean floating, jint frames, jboolean end) {
    try {
        if (!handle) throw std::invalid_argument("Pitch processor is closed");
        return array(env, reinterpret_cast<PitchProcessor*>(handle)->process(readPcm(env, data, bpf, channels, floating, frames), end));
    } catch (const std::exception& error) { fail(env, error); return nullptr; }
}
extern "C" JNIEXPORT void JNICALL Java_com_j5i_spatial8d_NativePreprocess_release(JNIEnv*, jclass, jlong handle) {
    delete reinterpret_cast<PitchProcessor*>(handle);
}
extern "C" JNIEXPORT jbyteArray JNICALL Java_com_j5i_spatial8d_NativePreprocess_run(JNIEnv* env, jclass, jbyteArray data, jint bpf, jint channels, jboolean floating, jlong frames, jint rate, jdouble speed, jdouble semitones, jboolean tape) {
    try {
        validate(rate, speed, semitones);
        auto pcm = readPcm(env, data, bpf, channels, floating, frames);
        PitchProcessor processor(rate, speed, semitones, tape);
        std::vector<int16_t> output;
        for (int64_t at = 0; at < frames; at += 4096) {
            const auto count = std::min<int64_t>(4096, frames - at);
            std::array<std::vector<float>, 2> block;
            for (int channel = 0; channel < 2; ++channel) block[channel].assign(pcm[channel].begin() + at, pcm[channel].begin() + at + count);
            auto result = processor.process(block, at + count == frames);
            output.insert(output.end(), result.begin(), result.end());
        }
        return array(env, output);
    } catch (const std::exception& error) { fail(env, error); return nullptr; }
}
