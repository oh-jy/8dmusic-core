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
        SeparationStft transform(size,hop,bins,times);
        auto output = inverse ? transform.decode(data) : transform.encode(data);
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
