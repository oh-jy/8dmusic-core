import argparse
import json
import pathlib
import subprocess
import tempfile
import time

import numpy as np
import onnxruntime as ort


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--config", type=pathlib.Path)
    parser.add_argument("model")
    parser.add_argument("dsp", nargs=argparse.REMAINDER)
    args = parser.parse_args()
    command = args.dsp[1:] if args.dsp[:1] == ["--"] else args.dsp
    if not command:
        parser.error("Supply the compiled separation-stft-tool command after --")
    options = ort.SessionOptions()
    options.intra_op_num_threads = 2
    options.inter_op_num_threads = 1
    session = ort.InferenceSession(args.model, options, providers=["CPUExecutionProvider"])
    metadata = session.get_modelmeta().custom_metadata_map
    if args.config:
        config = json.loads(args.config.read_text(encoding="utf-8"))
        size, hop, bins, times, rate = [int(config[key]) for key in ("fftSize", "hopLength", "bins", "timeFrames", "sampleRate")]
    else:
        size, hop, bins, times, rate = [int(metadata[key]) for key in ("n_fft", "hop_length", "dim_f", "dim_t", "sample_rate")]
    frames = hop * (times - 1)
    positions = np.arange(frames) / rate
    source = np.column_stack((.1*np.sin(2*np.pi*440*positions), .08*np.cos(2*np.pi*1700*positions))).astype("float32")
    window = (.5 - .5*np.cos(2*np.pi*np.arange(size)/size)).astype("float32")
    padded = np.pad(source, ((size//2, size//2), (0, 0)), mode="reflect")
    expected = np.empty((1, 4, bins, times), dtype="float32")
    for channel in range(2):
        for frame in range(times):
            spectrum = np.fft.rfft(padded[frame*hop:frame*hop+size, channel]*window)[:bins]
            expected[0, channel*2, :, frame] = spectrum.real
            expected[0, channel*2+1, :, frame] = spectrum.imag
    pathlib.Path("build/native-tests").mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="mdx-check-", dir="build/native-tests") as directory:
        folder = pathlib.Path(directory).resolve().relative_to(pathlib.Path.cwd())
        source.tofile(folder/"input.f32")

        def transform(mode, source_name, target_name):
            subprocess.run(command + [mode, str(size), str(hop), str(bins), str(times),
                           (folder/source_name).as_posix(), (folder/target_name).as_posix()], check=True)
            return np.fromfile(folder/target_name, dtype="float32")

        encoded = transform("encode", "input.f32", "spectrum.f32").reshape(expected.shape)
        spectrum_error = np.max(np.abs(expected-encoded))
        assert spectrum_error < .001, spectrum_error
        started = time.monotonic()
        estimated = session.run(None, {session.get_inputs()[0].name: encoded})[0]
        elapsed = time.monotonic()-started
        assert estimated.shape == encoded.shape and np.isfinite(estimated).all()
        estimated.tofile(folder/"estimated.f32")
        decoded = transform("decode", "estimated.f32", "output.f32").reshape(frames, 2)
        reference = np.zeros((frames, 2))
        weights = np.zeros(frames)
        for frame in range(times):
            start = frame*hop-size//2
            first, last = max(0, start), min(frames, start+size)
            window_part = window[first-start:last-start]
            weights[first:last] += window_part**2
            for channel in range(2):
                spectrum = np.zeros(size//2+1, dtype="complex64")
                spectrum[:bins] = estimated[0, channel*2, :, frame]+1j*estimated[0, channel*2+1, :, frame]
                waveform = np.fft.irfft(spectrum, n=size)
                reference[first:last, channel] += waveform[first-start:last-start]*window_part
        reference /= np.maximum(weights[:, None], 1e-8)
        waveform_error = np.max(np.abs(reference-decoded))
        residual = source-decoded
        reconstruction_error = np.max(np.abs(decoded+residual-source))
        assert np.isfinite(decoded).all() and waveform_error < 1e-5 and reconstruction_error < 1e-6
        print(f"Model {args.model}: shape={estimated.shape}, inference={elapsed:.3f}s")
        print(f"Native vs NumPy: spectrum={spectrum_error:.3g}, waveform={waveform_error:.3g}; stem sum={reconstruction_error:.3g}")


if __name__ == "__main__":
    main()
