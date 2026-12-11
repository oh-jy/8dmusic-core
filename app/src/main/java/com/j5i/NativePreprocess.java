package com.j5i.spatial8d;

public final class NativePreprocess {
    static { System.loadLibrary("spatialmp3"); }
    private NativePreprocess() {}
    public static native byte[] run(byte[] data, int bpf, int channels, boolean floating, long frames,
        int sampleRate, double speed, double semis, boolean tape);
    public static native long create(int sampleRate, double speed, double semis, boolean tape);
    public static native byte[] process(long handle, byte[] data, int bpf, int channels,
        boolean floating, int frames, boolean end);
    public static native void release(long handle);
}
