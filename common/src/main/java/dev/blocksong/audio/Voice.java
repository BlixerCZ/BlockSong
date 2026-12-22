package dev.blocksong.audio;

/**
 * One playing audio stream: decoder, resampling to the mixer rate, looping and a gain envelope.
 * Owned by the audio thread.
 */
final class Voice implements AutoCloseable {
    private static final int BLOCK_FRAMES = 2048;

    private final OggDecoder decoder;
    private final boolean loop;
    private final double step;
    private final float[] block = new float[BLOCK_FRAMES * 2];
    private int blockFrames;
    private int blockPos;
    private boolean exhausted;

    // Linear interpolation between frame "a" and frame "b".
    private float aL, aR, bL, bR;
    private double frac = 1.0; // forces fetching the first frames on the first sample

    private float gain;
    private float targetGain;
    private float gainStep; // per output frame
    private boolean stopWhenSilent;
    private int trailingFrames = 2;

    Voice(OggDecoder decoder, boolean loop, int outputRate) {
        this.decoder = decoder;
        this.loop = loop;
        this.step = (double) decoder.sampleRate() / outputRate;
    }

    /** Ramps the gain linearly to {@code target} over {@code frames} output frames. */
    void fadeTo(float target, int frames, boolean stopAtZero) {
        targetGain = target;
        stopWhenSilent = stopAtZero && target <= 0f;
        if (frames <= 0) {
            gain = target;
            gainStep = 0f;
        } else {
            gainStep = (target - gain) / frames;
        }
    }

    /** True once the voice will never produce sound again and can be removed. */
    boolean isFinished() {
        return (stopWhenSilent && gain <= 0f && gainStep == 0f) || (exhausted && trailingFrames <= 0);
    }

    /** True while fading out for good. */
    boolean isStopping() {
        return stopWhenSilent;
    }

    /** Adds {@code frames} stereo frames into {@code mix}. */
    void mixInto(float[] mix, int frames) {
        for (int i = 0; i < frames; i++) {
            while (frac >= 1.0) {
                aL = bL;
                aR = bR;
                nextFrame();
                frac -= 1.0;
            }
            float t = (float) frac;
            float l = aL + (bL - aL) * t;
            float r = aR + (bR - aR) * t;
            frac += step;

            if (gainStep != 0f) {
                gain += gainStep;
                if ((gainStep > 0f && gain >= targetGain) || (gainStep < 0f && gain <= targetGain)) {
                    gain = targetGain;
                    gainStep = 0f;
                }
            }
            mix[2 * i] += l * gain;
            mix[2 * i + 1] += r * gain;
        }
    }

    private void nextFrame() {
        if (blockPos >= blockFrames && !refill()) {
            bL = 0f;
            bR = 0f;
            trailingFrames--;
            return;
        }
        bL = block[2 * blockPos];
        bR = block[2 * blockPos + 1];
        blockPos++;
    }

    private boolean refill() {
        if (exhausted) {
            return false;
        }
        blockPos = 0;
        blockFrames = decoder.read(block, BLOCK_FRAMES);
        if (blockFrames == 0 && loop) {
            // Gapless loop: continue in the same output buffer from the first frame.
            decoder.rewind();
            blockFrames = decoder.read(block, BLOCK_FRAMES);
        }
        if (blockFrames == 0) {
            exhausted = true;
            return false;
        }
        return true;
    }

    @Override
    public void close() {
        decoder.close();
    }
}
