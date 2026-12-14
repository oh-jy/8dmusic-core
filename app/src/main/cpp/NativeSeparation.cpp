#include <jni.h>
#include <cstdio>
#include <memory>
#include <stdexcept>
#include "SeparationStft.h"

extern "C" JNIEXPORT jfloatArray JNICALL Java_com_j5i_spatial8d_SeparationDsp_stft(JNIEnv* env, jclass, jfloatArray input, jint size, jint hop, jint bins, jint times, jboolean inverse) {
    try {
        if (size < 256 || size > 16384 || size%2 || signalsmith::linear::FFT<float>::fastSizeAbove(size) != size ||
            hop < 1 || hop > size/2 || bins < 1 || bins > size/2 + 1 || times < 8 || times > 512 ||
            int64_t(4)*bins*times > 8*1024*1024 || hop*(times - 1) < size) throw std::invalid_argument("Unsupported STFT dimensions");
        int expected = inverse ? 4*bins*times : hop*(times - 1)*2;
        if (!input || env->GetArrayLength(input) != expected) throw std::invalid_argument("Invalid STFT input");
        std::vector<float> data(expected);
        env->GetFloatArrayRegion(input,0,expected,data.data());
        thread_local std::unique_ptr<SeparationStft> transform;
        thread_local int cachedSize = 0, cachedHop = 0, cachedBins = 0, cachedTimes = 0;
        if (!transform || cachedSize != size || cachedHop != hop || cachedBins != bins || cachedTimes != times) {
            transform = std::make_unique<SeparationStft>(size, hop, bins, times);
            cachedSize = size; cachedHop = hop; cachedBins = bins; cachedTimes = times;
        }
        auto output = inverse ? transform->decode(data) : transform->encode(data);
        auto result = env->NewFloatArray(output.size());
        if (result) env->SetFloatArrayRegion(result,0,output.size(),output.data());
        return result;
    } catch (const std::exception& error) {
        env->ThrowNew(env->FindClass("java/lang/IllegalArgumentException"),error.what()); return nullptr;
    }
}

extern "C" JNIEXPORT jfloatArray JNICALL Java_com_j5i_spatial8d_SeparationDsp_readSegment(JNIEnv* env, jclass, jstring path, jint sourceRate, jint targetRate, jlong start, jint frames) {
    if (!path || sourceRate < 8000 || sourceRate > 192000 || targetRate < 8000 || targetRate > 192000 || frames < 0 || frames > 4000000 || start < -1000000000000LL || start > 1000000000000LL) {
        env->ThrowNew(env->FindClass("java/lang/IllegalArgumentException"),"Invalid resampling input"); return nullptr;
    }
    try {
    const char* filename = env->GetStringUTFChars(path,nullptr);
    if (!filename) return nullptr;
    std::unique_ptr<FILE,decltype(&std::fclose)> file(std::fopen(filename,"rb"),std::fclose);
    env->ReleaseStringUTFChars(path,filename);
    if (!file) { env->ThrowNew(env->FindClass("java/io/IOException"),"Cannot open decoded audio"); return nullptr; }
    double ratio = double(sourceRate)/targetRate;
    int64_t first = int64_t(std::floor(start*ratio)) - 32;
    int64_t last = int64_t(std::ceil((start + frames)*ratio)) + 32;
    std::vector<float> input((last - first)*2,0), output(frames*2,0);
    int64_t begin = std::max<int64_t>(0,first);
    if (std::fseek(file.get(),0,SEEK_END) != 0) throw std::runtime_error("Cannot seek decoded audio");
    int64_t total = std::ftell(file.get())/8;
    int64_t count = std::max<int64_t>(0,std::min(last,total) - begin);
    if (count && (std::fseek(file.get(),begin*8,SEEK_SET) != 0 ||
        std::fread(input.data() + (begin - first)*2,8,count,file.get()) != size_t(count))) {
        throw std::runtime_error("Cannot read decoded audio");
    }
    file.reset();
    double cutoff = std::min(1.0,1/ratio)*.94;
    for (int frame = 0; frame < frames; ++frame) {
        double position = (start + frame)*ratio;
        if (sourceRate == targetRate) {
            for (int channel = 0; channel < 2; ++channel) output[frame*2 + channel] = input[(int64_t(position) - first)*2 + channel];
            continue;
        }
        int64_t center = int64_t(std::floor(position));
        double weight = 0, left = 0, right = 0;
        for (int offset = -31; offset <= 32; ++offset) {
            double distance = center + offset - position;
            double phase = M_PI*distance*cutoff;
            double value = (std::abs(phase) < 1e-9 ? cutoff : std::sin(phase)/(M_PI*distance))*(.5 + .5*std::cos(M_PI*distance/32));
            int64_t index = center + offset - first;
            left += input[index*2]*value; right += input[index*2 + 1]*value; weight += value;
        }
        output[frame*2] = left/weight; output[frame*2 + 1] = right/weight;
    }
    auto result = env->NewFloatArray(output.size());
    if (result) env->SetFloatArrayRegion(result,0,output.size(),output.data());
    return result;
    } catch (const std::exception& error) {
        env->ThrowNew(env->FindClass("java/io/IOException"),error.what()); return nullptr;
    }
}

extern "C" JNIEXPORT void JNICALL Java_com_j5i_spatial8d_SeparationDsp_resampleFile(JNIEnv* env, jclass,
    jstring sourcePath, jstring targetPath, jint sourceRate, jint targetRate, jlong sourceFrames) {
    if (!sourcePath || !targetPath || sourceRate < 8000 || sourceRate > 192000 ||
        targetRate < 8000 || targetRate > 192000 || sourceFrames < 0 || sourceFrames > 2000000000LL) {
        env->ThrowNew(env->FindClass("java/lang/IllegalArgumentException"), "Invalid resampling input");
        return;
    }
    try {
        const char* sourceName = env->GetStringUTFChars(sourcePath, nullptr);
        if (!sourceName) return;
        const char* targetName = env->GetStringUTFChars(targetPath, nullptr);
        if (!targetName) {
            env->ReleaseStringUTFChars(sourcePath, sourceName);
            return;
        }
        std::unique_ptr<FILE, decltype(&std::fclose)> source(std::fopen(sourceName, "rb"), std::fclose);
        std::unique_ptr<FILE, decltype(&std::fclose)> target(std::fopen(targetName, "wb"), std::fclose);
        env->ReleaseStringUTFChars(sourcePath, sourceName);
        env->ReleaseStringUTFChars(targetPath, targetName);
        if (!source || !target) throw std::runtime_error("Cannot open resampling files");
        if (sourceRate == targetRate) {
            std::vector<float> buffer(16384 * 2);
            int64_t remaining = sourceFrames;
            while (remaining > 0) {
                size_t count = size_t(std::min<int64_t>(remaining, 16384));
                if (std::fread(buffer.data(), 8, count, source.get()) != count ||
                    std::fwrite(buffer.data(), 8, count, target.get()) != count) {
                    throw std::runtime_error("Cannot copy decoded audio");
                }
                remaining -= int64_t(count);
            }
            return;
        }
        double ratio = double(sourceRate) / targetRate;
        int64_t outputFrames = int64_t(std::llround(double(sourceFrames) * targetRate / sourceRate));
        double cutoff = std::min(1.0, 1 / ratio) * .94;
        const int64_t chunk = 32768;
        std::vector<float> input, output(size_t(chunk) * 2);
        for (int64_t start = 0; start < outputFrames; start += chunk) {
            int64_t count = std::min<int64_t>(chunk, outputFrames - start);
            int64_t first = int64_t(std::floor(start * ratio)) - 32;
            int64_t last = int64_t(std::ceil((start + count) * ratio)) + 32;
            input.assign(size_t(last - first) * 2, 0);
            int64_t begin = std::max<int64_t>(0, first);
            int64_t end = std::min<int64_t>(sourceFrames, last);
            int64_t available = std::max<int64_t>(0, end - begin);
            if (available && (std::fseek(source.get(), begin * 8, SEEK_SET) != 0 ||
                std::fread(input.data() + (begin - first) * 2, 8, size_t(available), source.get()) != size_t(available))) {
                throw std::runtime_error("Cannot read decoded audio");
            }
            for (int64_t frame = 0; frame < count; ++frame) {
                double position = (start + frame) * ratio;
                int64_t center = int64_t(std::floor(position));
                double weight = 0, left = 0, right = 0;
                for (int offset = -31; offset <= 32; ++offset) {
                    double distance = center + offset - position;
                    double phase = M_PI * distance * cutoff;
                    double value = (std::abs(phase) < 1e-9 ? cutoff : std::sin(phase) / (M_PI * distance)) *
                        (.5 + .5 * std::cos(M_PI * distance / 32));
                    int64_t index = center + offset - first;
                    left += input[index * 2] * value;
                    right += input[index * 2 + 1] * value;
                    weight += value;
                }
                output[frame * 2] = left / weight;
                output[frame * 2 + 1] = right / weight;
            }
            if (std::fwrite(output.data(), 8, size_t(count), target.get()) != size_t(count)) {
                throw std::runtime_error("Cannot write resampled audio");
            }
        }
    } catch (const std::exception& error) {
        env->ThrowNew(env->FindClass("java/io/IOException"), error.what());
    }
}
