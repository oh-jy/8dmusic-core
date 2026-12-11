#pragma once
#include <algorithm>
#include <cmath>
#include <complex>
#include <vector>
#include "signalsmith-linear/fft.h"

class SeparationStft {
    int size, hop, bins, times, length;
    signalsmith::linear::FFT<float> fft;
    std::vector<float> window;
public:
    SeparationStft(int size, int hop, int bins, int times) : size(size), hop(hop), bins(bins), times(times),
        length(hop*(times - 1)), fft(size), window(size) {
        for (int sample = 0; sample < size; ++sample) window[sample] = .5f - .5f*std::cos(2*M_PI*sample/size);
    }
    std::vector<float> encode(const std::vector<float>& input) {
        std::vector<float> result(4*bins*times);
        std::vector<std::complex<float>> time(size), frequency(size);
        for (int channel = 0; channel < 2; ++channel) for (int frame = 0; frame < times; ++frame) {
            for (int sample = 0; sample < size; ++sample) {
                int index = frame*hop - size/2 + sample;
                if (index < 0) index = -index;
                if (index >= length) index = 2*length - 2 - index;
                time[sample] = input[index*2 + channel]*window[sample];
            }
            fft.fft(time.data(),frequency.data());
            for (int bin = 0; bin < bins; ++bin) {
                result[((channel*2)*bins + bin)*times + frame] = frequency[bin].real();
                result[((channel*2 + 1)*bins + bin)*times + frame] = frequency[bin].imag();
            }
        }
        return result;
    }
    std::vector<float> decode(const std::vector<float>& spectrum) {
        std::vector<float> result(length*2), weights(length);
        std::vector<std::complex<float>> frequency(size), time(size);
        for (int channel = 0; channel < 2; ++channel) for (int frame = 0; frame < times; ++frame) {
            std::fill(frequency.begin(),frequency.end(),std::complex<float>{});
            for (int bin = 0; bin < bins; ++bin) {
                frequency[bin] = {spectrum[((channel*2)*bins + bin)*times + frame], spectrum[((channel*2 + 1)*bins + bin)*times + frame]};
                if (bin > 0 && bin < size/2) frequency[size - bin] = std::conj(frequency[bin]);
            }
            fft.ifft(frequency.data(),time.data());
            for (int sample = 0; sample < size; ++sample) {
                int index = frame*hop - size/2 + sample;
                if (index < 0 || index >= length) continue;
                result[index*2 + channel] += time[sample].real()*window[sample]/size;
                if (channel == 0) weights[index] += window[sample]*window[sample];
            }
        }
        for (int sample = 0; sample < length; ++sample) for (int channel = 0; channel < 2; ++channel)
            result[sample*2 + channel] /= std::max(1e-8f,weights[sample]);
        return result;
    }
};
