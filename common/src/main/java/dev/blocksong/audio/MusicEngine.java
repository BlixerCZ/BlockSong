package dev.blocksong.audio;

import dev.blocksong.BlockSong;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Consumer;

/**
 * Plays music on its own thread through a software mixer and one OpenAL streaming source.
 *
 * <p>Threads: the public methods are called from the client thread. They queue commands that the
 * audio thread applies to the {@link Mixer}, which only the audio thread touches while it runs.
 * {@link #startOutput()} and {@link #stopOutput()} follow Minecraft's sound engine, because the
 * OpenAL context belongs to it: no OpenAL call may happen once it is being destroyed.
 */
public final class MusicEngine {
    public static final int SAMPLE_RATE = 48000;
    private static final long PUMP_INTERVAL_MS = 10;

    private final Mixer mixer = new Mixer(SAMPLE_RATE);
    private final Queue<Consumer<Mixer>> commands = new ConcurrentLinkedQueue<>();
    private Thread thread;
    private volatile boolean running;
    private volatile Stats stats = Stats.STOPPED;

    /**
     * A snapshot of the audio thread's state, refreshed every pump (~10 ms).
     *
     * @param outputRunning true while audio is being streamed to OpenAL
     * @param voices        number of streams in the mixer, including ones fading out
     * @param peak          peak level (0..1) of the most recent buffer
     * @param frozen        true while paused and silent; voices keep their position
     * @param underruns     times the output ran dry and had to restart since output started
     */
    public record Stats(boolean outputRunning, int voices, float peak, boolean frozen, int underruns) {
        static final Stats STOPPED = new Stats(false, 0, 0f, false, 0);
    }

    /** One stream to play: the encoded Ogg Vorbis file and its gain. */
    public record Stream(String name, byte[] oggData, float gain, boolean loop) {
    }

    /**
     * Streams opened and ready to play. Preparing parses the Ogg headers, so do it off the client
     * thread. Hand it to {@link #play} or {@link #close} it.
     */
    public static final class Prepared implements AutoCloseable {
        private final List<Voice> voices;
        private final float[] gains;
        private boolean consumed;

        private Prepared(List<Voice> voices, float[] gains) {
            this.voices = voices;
            this.gains = gains;
        }

        public boolean isEmpty() {
            return voices.isEmpty();
        }

        @Override
        public synchronized void close() {
            if (!consumed) {
                consumed = true;
                voices.forEach(Voice::close);
            }
        }

        private synchronized List<Voice> take() {
            if (consumed) {
                throw new IllegalStateException("Prepared streams already used or closed");
            }
            consumed = true;
            return voices;
        }
    }

    /**
     * Opens decoders for the streams. Safe on any thread. Streams that cannot be decoded are skipped
     * and logged.
     */
    public static Prepared prepare(List<Stream> streams) {
        List<Voice> voices = new ArrayList<>(streams.size());
        List<Float> gains = new ArrayList<>(streams.size());
        for (Stream s : streams) {
            try {
                voices.add(new Voice(OggDecoder.open(s.oggData()), s.loop(), SAMPLE_RATE));
                gains.add(s.gain());
            } catch (IOException e) {
                BlockSong.LOGGER.error("Cannot play {}: {}", s.name(), e.getMessage());
            }
        }
        float[] g = new float[gains.size()];
        for (int i = 0; i < g.length; i++) {
            g[i] = gains.get(i);
        }
        return new Prepared(List.copyOf(voices), g);
    }

    /**
     * Starts the prepared streams together, sample-aligned, under {@code key}, fading in over
     * {@code fadeInMs}. If {@code replaces} is not null, that playback fades out over {@code fadeOutMs}
     * starting on the very same frame, so a crossfade has no gap.
     */
    public void play(Object key, Prepared prepared, int fadeInMs, @Nullable Object replaces, int fadeOutMs) {
        List<Voice> voices = prepared.take();
        float[] gains = prepared.gains;
        commands.add(m -> {
            if (replaces != null) {
                m.fadeOutGroup(replaces, m.msToFrames(fadeOutMs));
            }
            int frames = m.msToFrames(fadeInMs);
            for (int i = 0; i < voices.size(); i++) {
                voices.get(i).fadeTo(gains[i], frames, false);
            }
            m.addGroup(key, voices);
        });
    }

    /** Fades out everything playing under {@code key}, then frees it. */
    public void stop(Object key, int fadeOutMs) {
        commands.add(m -> m.fadeOutGroup(key, m.msToFrames(fadeOutMs)));
    }

    public void stopAll(int fadeOutMs) {
        commands.add(m -> m.fadeOutAll(m.msToFrames(fadeOutMs)));
    }

    /** Sets the overall music volume, 0..1. Going all the way from 0 to 1 takes {@code rampMs}. */
    public void setVolume(float volume, int rampMs) {
        commands.add(m -> m.setVolume(volume, m.msToFrames(rampMs)));
    }

    /** Fades out and freezes the music, or fades it back in from where it froze. */
    public void setPaused(boolean paused, int fadeMs) {
        commands.add(m -> m.setPaused(paused, m.msToFrames(fadeMs)));
    }

    public Stats stats() {
        return stats;
    }

    /** Called right after Minecraft's sound engine has created its OpenAL context. */
    public synchronized void startOutput() {
        if (running) {
            return;
        }
        running = true;
        thread = new Thread(this::run, "BlockSong Music");
        thread.setDaemon(true);
        thread.start();
    }

    /** Called right before Minecraft's sound engine destroys its OpenAL context. Blocks until stopped. */
    public synchronized void stopOutput() {
        if (!running) {
            return;
        }
        running = false;
        thread.interrupt();
        try {
            thread.join(2000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        thread = null;
    }

    private void run() {
        OpenAlOutput output = null;
        try {
            output = OpenAlOutput.create(SAMPLE_RATE);
            if (output == null) {
                BlockSong.LOGGER.warn("No OpenAL context, music output disabled until the sound engine reloads");
                return;
            }
            applyCommands();
            output.start(mixer);
            while (running) {
                applyCommands();
                output.pump(mixer);
                stats = new Stats(true, mixer.voiceCount(), mixer.lastPeak(), mixer.isFrozen(), output.underruns());
                try {
                    Thread.sleep(PUMP_INTERVAL_MS);
                } catch (InterruptedException e) {
                    break;
                }
            }
        } catch (Throwable t) {
            BlockSong.LOGGER.error("Music thread crashed, music output stopped", t);
        } finally {
            if (output != null) {
                output.close();
            }
            stats = new Stats(false, mixer.voiceCount(), 0f, mixer.isFrozen(), 0);
            running = false;
        }
    }

    private void applyCommands() {
        Consumer<Mixer> command;
        while ((command = commands.poll()) != null) {
            command.accept(mixer);
        }
    }
}
