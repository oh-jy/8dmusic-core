#include "../app/src/main/cpp/SeparationStft.h"
#include <fstream>
#include <iostream>
#include <stdexcept>
#include <string>

int main(int argc, char** argv) {
    try {
        if (argc != 8) throw std::runtime_error("Usage: separation-stft-tool encode|decode fft hop bins times input.f32 output.f32");
        std::string mode = argv[1];
        int size = std::stoi(argv[2]), hop = std::stoi(argv[3]), bins = std::stoi(argv[4]), times = std::stoi(argv[5]);
        if ((mode != "encode" && mode != "decode") || size < 256 || size > 8192 || hop < 1 || hop > size/2 ||
            bins < 1 || bins > size/2 + 1 || times < 8 || times > 256 || hop*(times - 1) < size)
            throw std::runtime_error("Invalid transform parameters");
        int count = mode == "encode" ? hop*(times - 1)*2 : 4*bins*times;
        std::vector<float> input(count);
        std::ifstream source(argv[6],std::ios::binary|std::ios::ate);
        if (!source || source.tellg() != std::streamoff(count*sizeof(float))) throw std::runtime_error("Invalid input file length");
        source.seekg(0);
        if (!source.read(reinterpret_cast<char*>(input.data()),count*sizeof(float))) throw std::runtime_error("Cannot read input");
        SeparationStft transform(size,hop,bins,times);
        auto output = mode == "encode" ? transform.encode(input) : transform.decode(input);
        std::ofstream destination(argv[7],std::ios::binary);
        if (!destination.write(reinterpret_cast<const char*>(output.data()),output.size()*sizeof(float))) throw std::runtime_error("Cannot write output");
        return 0;
    } catch (const std::exception& error) {
        std::cerr << error.what() << "\n";
        return 1;
    }
}
