package dev.blocksong.audio;

import dev.blocksong.BlockSong;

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
     * @param underruns     times the output ran dry and had to restart since output started
     */
    public record Stats(boolean outputRunning, int voices, float peak, int underruns) {
        static final Stats STOPPED = new Stats(false, 0, 0f, 0);
    }

    /** One stream to play: the encoded Ogg Vorbis file and its starting gain. */
    public record Stream(String name, byte[] oggData, float gain, boolean loop) {
    }

    /**
     * Starts playing all streams together, sample-aligned, under {@code key}, fading in over
     * {@code fadeInMs}. Streams that cannot be decoded are skipped and logged.
     */
    public void play(Object key, List<Stream> streams, int fadeInMs) {
        List<Voice> voices = new ArrayList<>(streams.size());
        for (Stream s : streams) {
            try {
                Voice voice = new Voice(OggDecoder.open(s.oggData()), s.loop(), SAMPLE_RATE);
                voices.add(voice);
            } catch (IOException e) {
                BlockSong.LOGGER.error("Cannot play {}: {}", s.name(), e.getMessage());
            }
        }
        if (voices.isEmpty()) {
            return;
        }
        float[] gains = new float[voices.size()];
        for (int i = 0; i < gains.length; i++) {
            gains[i] = streams.get(i).gain();
        }
        commands.add(m -> {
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

    /** Sets the overall music volume, 0..1. */
    public void setVolume(float volume) {
        commands.add(m -> m.setVolume(volume));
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
                stats = new Stats(true, mixer.voiceCount(), mixer.lastPeak(), output.underruns());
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
            stats = new Stats(false, mixer.voiceCount(), 0f, 0);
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
