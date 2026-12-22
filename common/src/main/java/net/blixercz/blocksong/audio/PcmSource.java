package net.blixercz.blocksong.audio;

/** A stream of decoded audio, always interleaved stereo float. Used from one thread at a time. */
interface PcmSource extends AutoCloseable {
    int sampleRate();

    /** Length in frames, or 0 if unknown. */
    long lengthFrames();

    /**
     * Reads up to {@code frames} frames into {@code out}, starting at index 0.
     *
     * @return frames read, 0 at the end of the stream
     */
    int read(float[] out, int frames);

    /** Seeks back to the first frame. */
    void rewind();

    @Override
    void close();
}
