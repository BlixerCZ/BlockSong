package net.blixercz.blocksong.audio;

import net.blixercz.blocksong.BlockSong;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Plays music and ambient sounds on its own thread through a software mixer and one OpenAL streaming source.
 *
 * <p>Threads: the public methods are called from the client thread. They queue commands that the
 * audio thread applies to the {@link Mixer}, which only the audio thread touches while it runs.
 * {@link #startOutput()} and {@link #stopOutput()} follow Minecraft's sound engine, because the
 * OpenAL context belongs to it: no OpenAL call may happen once it is being destroyed.
 */
public final class MusicEngine {
    public static final int SAMPLE_RATE = 48000;
    private static final long PUMP_INTERVAL_MS = 10;
    /** The next song of a cycling playback is asked for this long before the current one ends. */
    private static final int PRELOAD_MS = 10_000;

    private final Mixer mixer = new Mixer(SAMPLE_RATE);
    private final Channel music = new Channel(mixer.music);
    private final Channel ambient = new Channel(mixer.ambient);
    private final Queue<Runnable> commands = new ConcurrentLinkedQueue<>();
    private Thread thread;
    private volatile boolean running;
    private volatile double load;

    /**
     * A snapshot of one channel, refreshed every pump (~10 ms).
     *
     * @param outputRunning true while audio is being streamed to OpenAL
     * @param voices        number of streams in the channel, including ones fading out or queued
     * @param peak          peak level (0..1) of the most recent buffer
     * @param frozen        true while paused and silent; voices keep their position
     * @param song          name of the song being heard, empty when none
     * @param gapSeconds    silence left before the next song, or -1 when not between songs
     * @param underruns     times the output ran dry and had to restart since output started
     */
    public record Stats(boolean outputRunning, int voices, float peak, boolean frozen, String song, float gapSeconds,
                        int underruns) {
        static final Stats STOPPED = new Stats(false, 0, 0f, false, "", -1f, 0);
    }

    /** One stream to play: the encoded Ogg Vorbis file and the index of its layer within the song. */
    public record Stream(String name, byte[] oggData, int layer) {
    }

    /**
     * A song opened and ready to play. Preparing parses the Ogg headers, so do it off the client
     * thread. Hand it to {@link Channel#play} or {@link Channel#queueNext}, or {@link #close} it.
     */
    public static final class Prepared implements AutoCloseable {
        private final Playback.Song song;
        private boolean consumed;

        private Prepared(Playback.Song song) {
            this.song = song;
        }

        public boolean isEmpty() {
            return song.voices().isEmpty();
        }

        @Override
        public synchronized void close() {
            if (!consumed) {
                consumed = true;
                song.close();
            }
        }

        private synchronized Playback.Song take() {
            if (consumed) {
                throw new IllegalStateException("Prepared streams already used or closed");
            }
            consumed = true;
            return song;
        }
    }

    /**
     * Opens decoders for the streams of a song. Safe on any thread. Streams that cannot be decoded are
     * skipped and logged.
     *
     * @param songIndex index of the song within its track
     */
    public static Prepared prepare(int songIndex, List<Stream> streams) {
        List<Voice> voices = new ArrayList<>(streams.size());
        for (Stream s : streams) {
            try {
                voices.add(new Voice(OggDecoder.open(s.oggData()), SAMPLE_RATE, s.layer()));
            } catch (IOException e) {
                BlockSong.LOGGER.error("Cannot play {}: {}", s.name(), e.getMessage());
            }
        }
        String name = String.join(" + ", streams.stream().map(Stream::name).toList());
        return new Prepared(new Playback.Song(songIndex, List.copyOf(voices), name));
    }

    /** A group of playbacks with its own volume and pause. */
    public final class Channel {
        private final Bus bus;
        private volatile Stats stats = Stats.STOPPED;
        private volatile Map<Object, Integer> needingNext = Map.of();

        private Channel(Bus bus) {
            this.bus = bus;
        }

        /**
         * Starts the prepared song's streams together, sample-aligned, under {@code key}, fading in over
         * {@code fadeInMs}. If {@code replaces} is not null, that playback fades out over {@code fadeOutMs}
         * starting on the very same frame, so a crossfade has no gap.
         *
         * @param levels volumes, {@code levels[song][layer]}, for every song that may play under this key
         * @param loop   the part of the song that repeats, or null for a cycling playback: when its streams end,
         *               it stays and goes on with the song from {@link #queueNext}
         */
        public void play(Object key, Prepared prepared, float[][] levels, int fadeInMs, @Nullable LoopPoints loop,
                         @Nullable Object replaces, int fadeOutMs) {
            Playback.Song song = prepared.take();
            commands.add(() -> {
                if (replaces != null) {
                    bus.stop(replaces, mixer.msToFrames(fadeOutMs));
                }
                bus.play(key, new Playback(song, levels, mixer.msToFrames(fadeInMs), loop));
            });
        }

        /**
         * Hands a playback over to another track without interrupting the current song, if that track has it
         * too. Only the audio thread knows for sure which song is playing, so the answer comes a moment later:
         * the song's index in the other track, or -1 if nothing has changed and the track has to be started
         * with {@link #play}. Until then, don't change the playback's volumes or next song.
         *
         * @param songs   the index in the other track for each song of the current one, or -1; null if both
         *                have the same songs, which also keeps the song queued next
         * @param levels  volumes for the songs of the other track, reached as in {@link #setLevels}
         * @param loop    as in {@link #play}, for the other track
         */
        public CompletableFuture<Integer> continueAs(Object key, int @Nullable [] songs, float[][] levels, int rampMs, @Nullable LoopPoints loop) {
            CompletableFuture<Integer> answer = new CompletableFuture<>();
            commands.add(() -> answer.complete(bus.continueAs(key, songs, levels, mixer.msToFrames(rampMs), loop)));
            return answer;
        }

        /** Changes the part of the song that repeats, without interrupting it. Not for cycling playbacks. */
        public void setLoop(Object key, LoopPoints points) {
            commands.add(() -> bus.setLoop(key, points));
        }

        /**
         * Sets the song a cycling playback plays next, {@code gapMs} after its current one ends (0 = without
         * a gap). Does nothing if the playback has been stopped meanwhile.
         */
        public void queueNext(Object key, Prepared prepared, int gapMs) {
            Playback.Song song = prepared.take();
            commands.add(() -> bus.queueNext(key, song, mixer.msToFrames(gapMs)));
        }

        /**
         * How many songs the cycling playback {@code key} has started after its first one, if it needs the
         * next one now; otherwise -1. Refreshed by the audio thread, so it may still ask for a moment after
         * {@link #queueNext}: queue only once per number.
         */
        public int cycleNeedingNext(Object key) {
            return needingNext.getOrDefault(key, -1);
        }

        /** Changes the volumes of a playback's layers. Going all the way from 0 to 1 takes {@code rampMs}. */
        public void setLevels(Object key, float[][] levels, int rampMs) {
            commands.add(() -> bus.setLevels(key, levels, mixer.msToFrames(rampMs)));
        }

        /** Fades out everything playing under {@code key}, then frees it. */
        public void stop(Object key, int fadeOutMs) {
            commands.add(() -> bus.stop(key, mixer.msToFrames(fadeOutMs)));
        }

        /** Sets the channel's volume, 0..1. Going all the way from 0 to 1 takes {@code rampMs}. */
        public void setVolume(float volume, int rampMs) {
            commands.add(() -> bus.setVolume(volume, mixer.msToFrames(rampMs)));
        }

        /** Fades out and freezes the channel, or fades it back in from where it froze. */
        public void setPaused(boolean paused, int fadeMs) {
            commands.add(() -> bus.setPaused(paused, mixer.msToFrames(fadeMs)));
        }

        public Stats stats() {
            return stats;
        }

        private void refresh(boolean outputRunning, int underruns) {
            needingNext = bus.needingNext(mixer.msToFrames(PRELOAD_MS));
            Playback active = bus.active();
            long gap = active != null ? active.gapLeft() : -1;
            stats = new Stats(outputRunning, bus.voiceCount(), outputRunning ? bus.lastPeak() : 0f, bus.isFrozen(),
                    active != null ? active.songName() : "", gap < 0 ? -1f : (float) gap / SAMPLE_RATE, underruns);
        }
    }

    /** Music: one track at a time. */
    public Channel music() {
        return music;
    }

    /** Ambient sounds, playing over the music. */
    public Channel ambient() {
        return ambient;
    }

    /** Share of one processor core used for decoding and mixing, 0..1. */
    public double load() {
        return load;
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
                refresh(true, output.underruns());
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
            refresh(false, 0);
            running = false;
        }
    }

    private void refresh(boolean outputRunning, int underruns) {
        music.refresh(outputRunning, underruns);
        ambient.refresh(outputRunning, underruns);
        load = mixer.load();
    }

    private void applyCommands() {
        Runnable command;
        while ((command = commands.poll()) != null) {
            command.run();
        }
    }
}
