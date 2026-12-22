package net.blixercz.blocksong.audio;

/**
 * One playing audio stream: source, resampling to the mixer rate, looping, a fade envelope and the volume
 * of its layer.
 * Owned by the audio thread.
 */
final class Voice implements AutoCloseable {
    private static final int BLOCK_FRAMES = 2048;

    private final PcmSource source;
    private boolean loop;
    private final double step;
    private final float[] block = new float[BLOCK_FRAMES * 2];
    private int blockFrames;
    private int blockPos;
    private long framesRead; // from the source, since its start
    private boolean exhausted;

    // Linear interpolation between frame "a" and frame "b".
    private float aL, aR, bL, bR;
    private double frac = 1.0; // forces fetching the first frames on the first sample

    private float gain;
    private float targetGain;
    private float gainStep; // per output frame
    private final int layer;
    /** Volume of the layer, independent of fading in and out. */
    private float level = 1f;
    private float targetLevel = 1f;
    private float levelStep; // per output frame
    private boolean stopWhenSilent;
    private int trailingFrames = 2;

    /** @param layer index of the layer it belongs to within its song */
    Voice(PcmSource source, boolean loop, int outputRate, int layer) {
        this.layer = layer;
        this.source = source;
        this.loop = loop;
        this.step = (double) source.sampleRate() / outputRate;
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

    int layer() {
        return layer;
    }

    /** Changes whether the source starts again at its end, while it is playing. */
    void setLoop(boolean loop) {
        this.loop = loop;
        if (loop) { // it may just have reached the end
            exhausted = false;
            trailingFrames = 2;
        }
    }

    /** Moves the layer's volume to {@code target}; the full range 0..1 takes {@code frames}. */
    void setLevel(float target, int frames) {
        targetLevel = target;
        levelStep = 1f / Math.max(1, frames);
    }

    /** Sets the layer's volume at once. */
    void startAtLevel(float target) {
        targetLevel = target;
        level = target;
    }

    /** True once the voice will never produce sound again and can be removed. */
    boolean isFinished() {
        return (stopWhenSilent && gain <= 0f && gainStep == 0f) || (exhausted && trailingFrames <= 0);
    }

    /** Output frames until the end of the source, or 0 if its length is unknown. Meaningless when looping. */
    long remainingFrames() {
        long left = source.lengthFrames() - framesRead + (blockFrames - blockPos);
        return (long) (Math.max(0, left) / step);
    }

    /**
     * Adds stereo frames into {@code mix} from frame {@code from} up to frame {@code to}.
     *
     * @return the frame where the voice ended, or {@code to} if it is still playing
     */
    int mixInto(float[] mix, int from, int to) {
        for (int i = from; i < to; i++) {
            if (exhausted && trailingFrames <= 0) {
                return i;
            }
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
            if (level != targetLevel) {
                level = level < targetLevel ? Math.min(targetLevel, level + levelStep) : Math.max(targetLevel, level - levelStep);
            }
            mix[2 * i] += l * gain * level;
            mix[2 * i + 1] += r * gain * level;
        }
        return to;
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
        blockFrames = source.read(block, BLOCK_FRAMES);
        if (blockFrames == 0 && loop) {
            // Gapless loop: continue in the same output buffer from the first frame.
            source.rewind();
            framesRead = 0;
            blockFrames = source.read(block, BLOCK_FRAMES);
        }
        framesRead += blockFrames;
        if (blockFrames == 0) {
            exhausted = true;
            return false;
        }
        return true;
    }

    @Override
    public void close() {
        source.close();
    }
}
