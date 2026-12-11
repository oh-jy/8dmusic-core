#define SPATIAL_STREAM_TEST
#include "../app/src/main/cpp/NativeSpatialPlayer.cpp"
#include "../app/src/main/cpp/PitchProcessor.h"
#include "../app/src/main/cpp/SeparationStft.h"
#include <iostream>

double spatialEnergy(double frequency, bool sideOnly) {
    constexpr int rate = 44100;
    Params params{rate,8,35,45,0,1,100,10,1.2,18,false,false,0};
    params.sourceDistance = 3;
    Renderer renderer(params);
    double energy = 0;
    for (int at = 0; at < rate*8; at += 4096) {
        int count = std::min(4096, rate*8 - at);
        std::vector<float> input(count*2);
        for (int frame = 0; frame < count; ++frame) {
            float sample = .08f*std::sin(2*PI*frequency*(at + frame)/rate);
            input[frame] = sideOnly ? 0 : sample;
            input[count + frame] = sample;
        }
        std::vector<int16_t> output(count*2);
        renderer.block(input,0,count,output,0,0,at,true);
        for (auto sample : output) energy += double(sample)*sample;
    }
    return energy;
}

int main() {
    for (int fftSize : {1024, 5120, 6144, 7680}) {
        int hop = fftSize/4, times = 32, frames = hop*(times - 1);
        std::vector<float> input(frames*2);
        for (int frame = 0; frame < frames; ++frame) {
            input[frame*2] = .2f*std::sin(2*PI*440*frame/44100);
            input[frame*2 + 1] = .15f*std::cos(2*PI*1700*frame/44100);
        }
        SeparationStft stft(fftSize,hop,fftSize/2 + 1,times);
        auto output = stft.decode(stft.encode(input));
        double error = 0;
        for (size_t sample = 0; sample < input.size(); ++sample) error = std::max(error, double(std::abs(input[sample] - output[sample])));
        std::cout << "STFT fft=" << fftSize << " max error=" << error << "\n";
        if (error > 1e-5) return 1;
    }
    double mid = spatialEnergy(1000, false);
    double high = spatialEnergy(8000, false);
    double side = spatialEnergy(1000, true);
    std::cout << "standard 8kHz/1kHz=" << 10*std::log10(high/mid)
              << " dB; stereo side/mid=" << 10*std::log10(side/mid) << " dB\n";
    if (side < mid*.25 || high < mid*.4) return 1;
    for (double speed : {.5, 1.0, 1.7, 2.0}) {
        PitchProcessor processor(44100,speed,3,false);
        int frames = 44100*2, outputFrames = 0;
        double left = 0, right = 0;
        std::vector<int16_t> rendered;
        for (int at = 0; at < frames; at += 4096) {
            int count = std::min(4096,frames - at);
            std::array<std::vector<float>,2> input;
            for (auto& channel : input) channel.resize(count);
            for (int frame = 0; frame < count; ++frame) input[0][frame] = .2f*std::sin(2*PI*440*(at + frame)/44100);
            auto output = processor.process(input, at + count == frames);
            outputFrames += output.size()/2;
            rendered.insert(rendered.end(),output.begin(),output.end());
            for (size_t frame = 0; frame < output.size()/2; ++frame) {
                left += double(output[frame*2])*output[frame*2];
                right += double(output[frame*2 + 1])*output[frame*2 + 1];
            }
        }
        std::cout << "pitch speed=" << speed << " frames=" << outputFrames << " right energy=" << right << "\n";
        if (outputFrames != std::llround(frames/speed) || left < 1e8 || right > left*.0001) return 1;
        int begin = outputFrames/4, end = outputFrames*3/4, crossings = 0;
        for (int frame = begin + 1; frame < end; ++frame) if (rendered[(frame - 1)*2] <= 0 && rendered[frame*2] > 0) ++crossings;
        double frequency = crossings*44100.0/(end - begin);
        double expected = 440*std::pow(2.0,3.0/12);
        std::cout << "pitch frequency=" << frequency << " expected=" << expected << "\n";
        if (std::abs(frequency - expected) > 5) return 1;
    }
    PitchProcessor bypass(44100,1,0,false);
    std::array<std::vector<float>,2> input{{{.25f,-.5f,0.f}, {-.75f,.125f,0.f}}};
    auto direct = bypass.process(input,true);
    if (direct != std::vector<int16_t>{8192,-24576,-16384,4096,0,0}) return 1;
}
