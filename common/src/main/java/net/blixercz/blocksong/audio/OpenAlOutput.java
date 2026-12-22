package net.blixercz.blocksong.audio;

import net.blixercz.blocksong.BlockSong;
import org.lwjgl.openal.AL10;
import org.lwjgl.openal.ALC10;
import org.lwjgl.system.MemoryUtil;

import java.nio.ShortBuffer;

/**
 * One OpenAL streaming source in Minecraft's own OpenAL context, fed with PCM from the {@link Mixer}.
 * The source is non-positional, so it plays like vanilla music. Use it from the audio thread only.
 */
final class OpenAlOutput implements AutoCloseable {
    private static final int BUFFER_COUNT = 4;
    private static final int BUFFER_FRAMES = 4096; // ~85 ms at 48 kHz, ~340 ms queued in total

    private final int source;
    private final int[] buffers = new int[BUFFER_COUNT];
    private final ShortBuffer pcm = MemoryUtil.memAllocShort(BUFFER_FRAMES * 2);
    private final int rate;
    private int underruns;

    private OpenAlOutput(int source, int rate) {
        this.source = source;
        this.rate = rate;
    }

    /** Returns null when there is no current OpenAL context (sound engine not loaded). */
    static OpenAlOutput create(int rate) {
        if (ALC10.alcGetCurrentContext() == MemoryUtil.NULL) {
            return null;
        }
        AL10.alGetError();
        int source = AL10.alGenSources();
        if (AL10.alGetError() != AL10.AL_NO_ERROR) {
            BlockSong.LOGGER.error("Could not create an OpenAL source for music");
            return null;
        }
        OpenAlOutput out = new OpenAlOutput(source, rate);
        AL10.alSourcei(source, AL10.AL_SOURCE_RELATIVE, AL10.AL_TRUE);
        AL10.alSource3f(source, AL10.AL_POSITION, 0f, 0f, 0f);
        AL10.alSourcef(source, AL10.AL_ROLLOFF_FACTOR, 0f);
        AL10.alSourcef(source, AL10.AL_GAIN, 1f);
        AL10.alGenBuffers(out.buffers);
        if (AL10.alGetError() != AL10.AL_NO_ERROR) {
            BlockSong.LOGGER.error("Could not create OpenAL buffers for music");
            out.close();
            return null;
        }
        return out;
    }

    /** Fills every buffer and starts playback. */
    void start(Mixer mixer) {
        for (int buffer : buffers) {
            fill(buffer, mixer);
            AL10.alSourceQueueBuffers(source, buffer);
        }
        AL10.alSourcePlay(source);
    }

    /** Refills the buffers OpenAL has finished with; call it often (every ~10 ms). */
    void pump(Mixer mixer) {
        int processed = AL10.alGetSourcei(source, AL10.AL_BUFFERS_PROCESSED);
        while (processed-- > 0) {
            int buffer = AL10.alSourceUnqueueBuffers(source);
            fill(buffer, mixer);
            AL10.alSourceQueueBuffers(source, buffer);
        }
        if (AL10.alGetSourcei(source, AL10.AL_SOURCE_STATE) != AL10.AL_PLAYING) {
            // Buffer underrun (e.g. a long GC pause): resume.
            underruns++;
            AL10.alSourcePlay(source);
        }
    }

    int underruns() {
        return underruns;
    }

    private void fill(int buffer, Mixer mixer) {
        pcm.clear();
        mixer.render(pcm, BUFFER_FRAMES);
        pcm.flip();
        AL10.alBufferData(buffer, AL10.AL_FORMAT_STEREO16, pcm, rate);
    }

    @Override
    public void close() {
        AL10.alSourceStop(source);
        AL10.alSourcei(source, AL10.AL_BUFFER, 0);
        AL10.alDeleteSources(source);
        AL10.alDeleteBuffers(buffers);
        MemoryUtil.memFree(pcm);
    }
}
