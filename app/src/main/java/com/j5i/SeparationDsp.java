package com.j5i.spatial8d;

public final class SeparationDsp {
    static { System.loadLibrary("spatialmp3"); }
    private SeparationDsp() {}
    public static native float[] stft(float[] input, int fft, int hop, int bins, int times, boolean inverse);
    public static native float[] readSegment(String path, int sourceRate, int targetRate, long start, int frames);
    public static native void resampleFile(String sourcePath, String targetPath,
        int sourceRate, int targetRate, long sourceFrames);
}
