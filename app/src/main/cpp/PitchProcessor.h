#pragma once

#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>
#include <vector>
#include "signalsmith-stretch/signalsmith-stretch.h"

class PitchProcessor {
    signalsmith::stretch::SignalsmithStretch<float> stretch{0};
    double speed;
    int64_t inputFrames = 0;
    int64_t generatedFrames = 0;
    int64_t deliveredFrames = 0;
    int64_t latency;
    bool finished = false;
    bool bypass;

    void render(const std::array<std::vector<float>, 2>& input, int frames,
                int outputFrames, std::vector<int16_t>& result) {
        std::array<std::vector<float>, 2> output;
        for (auto& channel : output) channel.resize(outputFrames);
        stretch.process(input, frames, output, outputFrames);
        const int discard = int(std::min<int64_t>(outputFrames, std::max<int64_t>(0, latency - generatedFrames)));
        generatedFrames += outputFrames;
        for (int frame = discard; frame < outputFrames; ++frame) {
            for (int channel = 0; channel < 2; ++channel) {
                const float value = output[channel][frame];
                result.push_back(int16_t(std::clamp(std::lround((std::isfinite(value) ? value : 0.f)*32768), -32768L, 32767L)));
            }
        }
        deliveredFrames += outputFrames - discard;
    }

public:
    PitchProcessor(int sampleRate, double playbackSpeed, double semitones, bool tape) : speed(playbackSpeed), bypass(playbackSpeed == 1 && semitones == 0) {
        stretch.presetDefault(2, float(sampleRate));
        stretch.setTransposeFactor(float(std::pow(2.0, semitones/12.0)*(tape ? speed : 1.0)));
        latency = std::llround(stretch.inputLatency()/speed) + stretch.outputLatency();
    }

    std::vector<int16_t> process(const std::array<std::vector<float>, 2>& input, bool end) {
        if (finished) return {};
        const int frames = int(input[0].size());
        if (bypass) {
            std::vector<int16_t> result(frames*2);
            for (int frame = 0; frame < frames; ++frame) for (int channel = 0; channel < 2; ++channel) {
                float value = input[channel][frame];
                result[frame*2 + channel] = int16_t(std::clamp(std::lround((std::isfinite(value) ? value : 0.f)*32768), -32768L, 32767L));
            }
            finished = end;
            return result;
        }
        inputFrames += frames;
        const int64_t target = std::llround(inputFrames/speed);
        const int outputFrames = int(target - generatedFrames);
        std::vector<int16_t> result;
        if (frames > 0 && outputFrames > 0) render(input, frames, outputFrames, result);
        if (end) {
            const int remaining = int(target - deliveredFrames);
            const int outputPadding = int(std::max<int64_t>(0, latency - generatedFrames)) + remaining;
            if (outputPadding > 0) {
                std::array<std::vector<float>, 2> zeros;
                const int inputPadding = int(std::ceil(outputPadding*speed));
                for (auto& channel : zeros) channel.resize(inputPadding);
                render(zeros, inputPadding, outputPadding, result);
            }
            finished = true;
        }
        return result;
    }
};
