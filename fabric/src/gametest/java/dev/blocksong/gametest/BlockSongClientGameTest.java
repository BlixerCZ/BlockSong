package dev.blocksong.gametest;

import dev.blocksong.audio.MusicEngine;
import dev.blocksong.music.MusicDirector;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.sounds.SoundSource;

/**
 * Checks the music pipeline in a real client: the test loop starts in a world and produces sound,
 * vanilla music stays silent, output survives a sound engine reload, and music stops after leaving.
 */
@SuppressWarnings("UnstableApiUsage")
public class BlockSongClientGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        MusicDirector director = MusicDirector.get();
        check(!context.computeOnClient(m -> director.isActive()), "BlockSong must be inactive on the title screen");

        try (TestSingleplayerContext singleplayer = context.worldBuilder().create()) {
            singleplayer.getConnection().waitForChunksRender();
            context.waitTicks(60);

            check(context.computeOnClient(m -> director.isActive()), "BlockSong must be active in a world");
            MusicEngine.Stats stats = director.engine().stats();
            log("in world", stats);
            check(stats.outputRunning(), "audio output must be running");
            check(stats.voices() == 1, "exactly one voice must play, got " + stats.voices());
            // The gametest profile sets the music slider to 0: BlockSong must respect it...
            check(stats.peak() == 0f, "music slider is 0, output must be silent, peak " + stats.peak());

            // ...and play once the slider is turned up.
            context.runOnClient(m -> m.options.getSoundSourceOptionInstance(SoundSource.MUSIC).set(1.0));
            context.waitTicks(20);
            stats = director.engine().stats();
            log("music volume 1.0", stats);
            check(stats.peak() > 0.01f, "output must not be silent, peak " + stats.peak());
            check(stats.underruns() == 0, "no buffer underruns expected, got " + stats.underruns());
            check(context.computeOnClient(m -> m.getMusicManager().getCurrentMusicTranslationKey()) == null,
                    "vanilla music must not play");

            // F3+T style sound engine reload: output must stop before the OpenAL context dies and come back.
            context.runOnClient(m -> m.getSoundManager().reload());
            context.waitTicks(40);
            stats = director.engine().stats();
            log("after sound reload", stats);
            check(stats.outputRunning(), "audio output must restart after a sound engine reload");
            check(stats.peak() > 0.01f, "music must continue after a reload, peak " + stats.peak());

            context.takeScreenshot("blocksong-in-world");
        }

        context.waitTicks(80); // fade-out (2 s) plus the queued buffers
        check(!context.computeOnClient(m -> director.isActive()), "BlockSong must be inactive after leaving the world");
        MusicEngine.Stats stats = director.engine().stats();
        log("after leaving", stats);
        check(stats.voices() == 0, "all voices must be freed after the fade-out, got " + stats.voices());
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static void log(String when, MusicEngine.Stats stats) {
        System.out.println("[BlockSong test] " + when + ": " + stats);
    }
}
