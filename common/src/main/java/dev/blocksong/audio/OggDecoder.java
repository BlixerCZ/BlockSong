package dev.blocksong.audio;

import org.lwjgl.stb.STBVorbis;
import org.lwjgl.stb.STBVorbisInfo;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

/**
 * Decodes an Ogg Vorbis file held in memory with stb_vorbis (bundled with LWJGL in Minecraft).
 * Output is always interleaved stereo float. Not thread-safe: use it from one thread only.
 */
public final class OggDecoder implements AutoCloseable {
    private final ByteBuffer fileData;
    private final long handle;
    private final int channels;
    private final int sampleRate;
    private final long lengthFrames;
    private FloatBuffer scratch;

    private OggDecoder(ByteBuffer fileData, long handle, int channels, int sampleRate, long lengthFrames) {
        this.fileData = fileData;
        this.handle = handle;
        this.channels = channels;
        this.sampleRate = sampleRate;
        this.lengthFrames = lengthFrames;
    }

    /** Opens a decoder over a copy of {@code bytes}; the decoder must be closed to free native memory. */
    public static OggDecoder open(byte[] bytes) throws IOException {
        ByteBuffer data = MemoryUtil.memAlloc(bytes.length);
        data.put(bytes).flip();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer error = stack.mallocInt(1);
            long handle = STBVorbis.stb_vorbis_open_memory(data, error, null);
            if (handle == MemoryUtil.NULL) {
                MemoryUtil.memFree(data);
                throw new IOException("Not a valid Ogg Vorbis stream (stb_vorbis error " + error.get(0) + ")");
            }
            STBVorbisInfo info = STBVorbisInfo.malloc(stack);
            STBVorbis.stb_vorbis_get_info(handle, info);
            int channels = info.channels();
            int rate = info.sample_rate();
            long length = Integer.toUnsignedLong(STBVorbis.stb_vorbis_stream_length_in_samples(handle));
            if (channels < 1 || rate <= 0) {
                STBVorbis.stb_vorbis_close(handle);
                MemoryUtil.memFree(data);
                throw new IOException("Unsupported Ogg Vorbis stream: " + channels + " channels, " + rate + " Hz");
            }
            return new OggDecoder(data, handle, channels, rate, length);
        }
    }

    public int sampleRate() {
        return sampleRate;
    }

    public int channels() {
        return channels;
    }

    /** Length in frames, or 0 if unknown. */
    public long lengthFrames() {
        return lengthFrames;
    }

    /**
     * Decodes up to {@code frames} frames into {@code out} as interleaved stereo, starting at index 0.
     * Mono is copied to both channels; for more than two channels only the first two are used.
     *
     * @return frames decoded, 0 at the end of the stream
     */
    public int read(float[] out, int frames) {
        int floats = frames * channels;
        if (scratch == null || scratch.capacity() < floats) {
            if (scratch != null) {
                MemoryUtil.memFree(scratch);
            }
            scratch = MemoryUtil.memAllocFloat(floats);
        }
        scratch.clear().limit(floats);
        int got = STBVorbis.stb_vorbis_get_samples_float_interleaved(handle, channels, scratch);
        if (channels == 2) {
            scratch.get(0, out, 0, got * 2);
        } else if (channels == 1) {
            for (int i = 0; i < got; i++) {
                float s = scratch.get(i);
                out[2 * i] = s;
                out[2 * i + 1] = s;
            }
        } else {
            for (int i = 0; i < got; i++) {
                out[2 * i] = scratch.get(i * channels);
                out[2 * i + 1] = scratch.get(i * channels + 1);
            }
        }
        return got;
    }

    /** Seeks back to the first frame. */
    public void rewind() {
        STBVorbis.stb_vorbis_seek_start(handle);
    }

    @Override
    public void close() {
        STBVorbis.stb_vorbis_close(handle);
        MemoryUtil.memFree(fileData);
        if (scratch != null) {
            MemoryUtil.memFree(scratch);
            scratch = null;
        }
    }
}
