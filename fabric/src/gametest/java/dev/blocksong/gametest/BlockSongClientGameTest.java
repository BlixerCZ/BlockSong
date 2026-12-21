package dev.blocksong.gametest;

import dev.blocksong.audio.MusicEngine;
import dev.blocksong.debug.BlockSongDebug;
import dev.blocksong.music.MusicDirector;
import dev.blocksong.script.TrackDefinition;
import dev.blocksong.script.TrackLibrary;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundSource;

import java.util.stream.Collectors;

/**
 * Checks the music pipeline in a real client, using the test tracks in
 * {@code src/gametest/resources/assets/blocksong_test/blocksong/tracks}:
 * track loading and error reporting, choosing a track by its condition, switching when the condition
 * changes, volume handling, a sound engine reload, and stopping after leaving the world.
 */
@SuppressWarnings("UnstableApiUsage")
public class BlockSongClientGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        MusicDirector director = MusicDirector.get();
        check(!context.computeOnClient(m -> director.isActive()), "BlockSong must be inactive on the title screen");

        TrackLibrary.Snapshot library = TrackLibrary.get().snapshot();
        log("tracks: " + library.tracks().stream().map(TrackDefinition::id).collect(Collectors.joining(", ")));
        check(hasTrack(library, "blocksong:overworld_day"), "the built-in examples pack must be loaded");
        check(hasTrack(library, "blocksong_test:always"), "the test tracks must be loaded");
        check(library.errors().size() == 1 && library.errors().getFirst().message().contains("did you mean 'is_day'"),
                "exactly the broken test track must fail, with a suggestion; errors: " + library.errors());

        try (TestSingleplayerContext singleplayer = context.worldBuilder().create()) {
            singleplayer.getServer().runCommand("time set noon");
            singleplayer.getConnection().waitForChunksRender();
            // The gametest profile sets the music slider to 0.
            context.runOnClient(m -> m.options.getSoundSourceOptionInstance(SoundSource.MUSIC).set(1.0));
            context.waitTicks(40);

            check(currentTrack(context).equals("blocksong_test:always"), "the 'always' test track must play at noon, got " + currentTrack(context));
            MusicEngine.Stats stats = director.engine().stats();
            log("at noon: " + stats);
            check(stats.outputRunning() && stats.peak() > 0.01f, "music must be audible: " + stats);
            check(context.computeOnClient(m -> m.getMusicManager().getCurrentMusicTranslationKey()) == null, "vanilla music must not play");

            MusicDirector.Performance perf = context.computeOnClient(m -> director.performance());
            log("performance: " + perf);
            check(perf.lastLoad() != null && perf.lastLoad().thread().equals("BlockSong Loader"),
                    "sound files must be loaded on the loader thread: " + perf.lastLoad());
            check(perf.tick().samples() > 0 && perf.tick().avgMicros() < 500,
                    "BlockSong must stay cheap on the client thread: " + perf.tick());
            context.waitTicks(210); // let the 10 s statistics window fill with steady-state ticks
            MusicDirector.Performance steady = context.computeOnClient(m -> director.performance());
            log("steady performance: " + steady);
            check(steady.tick().avgMicros() < 100, "steady-state cost must stay under 0.1 ms per tick: " + steady.tick());
            String status = context.computeOnClient(m -> text(BlockSongDebug.status(m)));
            check(status.contains("Main thread: tick avg") && status.contains("on 'BlockSong Loader'"),
                    "/blocksong status must show performance: " + status);

            String eval = context.computeOnClient(m -> text(BlockSongDebug.eval(m, "in_dimension('overworld') && is_day && structures_known")));
            check(eval.endsWith("= true"), "/blocksong eval must report true, got: " + eval);
            String evalError = context.computeOnClient(m -> text(BlockSongDebug.eval(m, "is_day &&")));
            check(evalError.contains("Unexpected end of expression"), "/blocksong eval must report syntax errors, got: " + evalError);

            // Switching: the higher-priority 'night' track takes over after the switch delay.
            singleplayer.getServer().runCommand("time set midnight");
            context.waitTicks(MusicDirector.SWITCH_DELAY_TICKS + 3 * MusicDirector.EVAL_INTERVAL_TICKS + 20);
            check(currentTrack(context).equals("blocksong_test:night"), "the 'night' test track must play at midnight, got " + currentTrack(context));
            stats = director.engine().stats();
            log("at midnight: " + stats);
            check(stats.voices() == 1 && stats.peak() > 0.01f, "the old track must have faded out and the new one play: " + stats);
            check(stats.underruns() == 0, "no buffer underruns expected: " + stats);

            // F3+T style sound engine reload: output must stop before the OpenAL context dies and come back.
            context.runOnClient(m -> m.getSoundManager().reload());
            context.waitTicks(40);
            stats = director.engine().stats();
            log("after sound reload: " + stats);
            check(stats.outputRunning() && stats.peak() > 0.01f, "music must continue after a sound engine reload: " + stats);

            context.takeScreenshot("blocksong-in-world");
        }

        context.waitTicks(40);
        check(!context.computeOnClient(m -> director.isActive()), "BlockSong must be inactive after leaving the world");
        MusicEngine.Stats stats = director.engine().stats();
        log("after leaving: " + stats);
        check(stats.voices() == 0, "all voices must be freed after the fade-out: " + stats);
    }

    private static String currentTrack(ClientGameTestContext context) {
        return context.computeOnClient(m -> {
            TrackDefinition track = MusicDirector.get().currentTrack();
            return track == null ? "<none>" : track.id();
        });
    }

    private static boolean hasTrack(TrackLibrary.Snapshot library, String id) {
        return library.tracks().stream().anyMatch(t -> t.id().equals(id));
    }

    private static String text(java.util.List<Component> lines) {
        return lines.stream().map(Component::getString).collect(Collectors.joining("\n"));
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static void log(String message) {
        System.out.println("[BlockSong test] " + message);
    }
}
