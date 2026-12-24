package net.blixercz.blocksong.gametest;

import net.blixercz.blocksong.audio.MusicEngine;
import net.blixercz.blocksong.audio.OggDecoder;
import net.blixercz.blocksong.blocks.BlockScanner;
import net.blixercz.blocksong.config.BlockSongConfig;
import net.blixercz.blocksong.config.ConfigManager;
import net.blixercz.blocksong.debug.BlockSongDebug;
import net.blixercz.blocksong.music.MusicDirector;
import net.blixercz.blocksong.music.StructureTracker;
import net.blixercz.blocksong.script.TrackDefinition;
import net.blixercz.blocksong.script.TrackLibrary;
import net.blixercz.blocksong.script.expr.IdPattern;
import net.blixercz.blocksong.structures.StructureSender;
import net.blixercz.blocksong.version.Game;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.WinScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.sounds.Musics;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.block.state.BlockState;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Checks the music pipeline in a real client, using the test tracks in
 * {@code src/gametest/resources/assets/blocksong_test/blocksong/tracks}:
 * track loading and error reporting, choosing a track by its condition, switching when the condition
 * changes, menu and credits music, advancements, volume handling, a sound engine reload, pausing for a jukebox, the volume in the background,
 * weather, entities and boss bars, going on with a song that several tracks have,
 * block conditions, layers and ambient tracks, several songs with a delay between them, and stopping after leaving the world.
 *
 * <p>The other loader projects run this file too, with their own {@link TestVersion} and a stand-in for
 * Fabric's gametest API.
 */
@SuppressWarnings("UnstableApiUsage")
public class BlockSongClientGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        MusicDirector director = MusicDirector.get();
        TrackLibrary.Snapshot library = TrackLibrary.get().snapshot();
        log("tracks: " + library.tracks().stream().map(TrackDefinition::id).collect(Collectors.joining(", ")));
        check(hasTrack(library, "blocksong:overworld_day"), "the built-in examples pack must be loaded");
        check(hasTrack(library, "blocksong_test:always"), "the test tracks must be loaded");
        check(library.errors().size() == 1 && library.errors().getFirst().message().contains("did you mean 'is_day'"),
                "exactly the broken test track must fail, with a suggestion; errors: " + library.errors());

        if ("servers".equals(System.getenv("BLOCKSONG_TEST"))) { // a shortcut while working on this part
            context.runOnClient(m -> m.options.getSoundSourceOptionInstance(SoundSource.MUSIC).set(1.0));
            testServers(context);
            return;
        }
        testMenuAndCredits(context);

        TestWorldSave save;
        try (TestSingleplayerContext singleplayer = context.worldBuilder().create()) {
            save = singleplayer.getWorldSave();
            singleplayer.getServer().runCommand("time set noon");
            singleplayer.getConnection().waitForChunksRender();
            context.waitTicks(50);
            testAdvancement(context, singleplayer);

            check(currentTrack(context).equals("blocksong_test:always"), "the 'always' test track must play at noon, got " + currentTrack(context));
            MusicEngine.Stats stats = director.engine().music().stats();
            log("at noon: " + stats);
            check(stats.outputRunning() && stats.peak() > 0.01f, "music must be audible: " + stats);
            check(!context.computeOnClient(TestVersion::isVanillaMusicPlaying), "vanilla music must not play");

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

            testServerCost(singleplayer);

            // Switching: the higher-priority 'night' track takes over after the switch delay.
            singleplayer.getServer().runCommand("time set midnight");
            context.waitTicks(MusicDirector.SWITCH_DELAY_TICKS + 3 * MusicDirector.EVAL_INTERVAL_TICKS + 20);
            check(currentTrack(context).equals("blocksong_test:night"), "the 'night' test track must play at midnight, got " + currentTrack(context));
            stats = director.engine().music().stats();
            log("at midnight: " + stats);
            check(stats.voices() == 1 && stats.peak() > 0.01f, "the old track must have faded out and the new one play: " + stats);
            check(stats.underruns() == 0, "no buffer underruns expected: " + stats);

            // F3+T style sound engine reload: output must stop before the OpenAL context dies and come back.
            context.runOnClient(m -> m.getSoundManager().reload());
            context.waitTicks(40);
            stats = director.engine().music().stats();
            log("after sound reload: " + stats);
            check(stats.outputRunning() && stats.peak() > 0.01f, "music must continue after a sound engine reload: " + stats);

            testJukebox(context, singleplayer);
            testWindowInBackground(context);

            testEnvironment(context, singleplayer);
            testLayersAndAmbient(context, singleplayer);
            testBlocks(context, singleplayer);
            testSongsWithDelay(context, singleplayer);
            testSharedSongs(context, singleplayer);
            testSeeking(context, "blocksong", "sounds/example/day.ogg");
            testSeeking(context, "blocksong_test", "sounds/intro.ogg");
            testLoopPoints(context, singleplayer);

            context.takeScreenshot("blocksong-in-world");
        }

        context.waitTicks(40);
        check(currentTrack(context).equals("blocksong_test:menu"), "menu music must return after leaving the world, got " + currentTrack(context));
        MusicEngine.Stats stats = director.engine().music().stats();
        log("after leaving: " + stats);
        check(stats.voices() == 1 && stats.song().equals("blocksong_test:low"), "only the menu music may be left after the fade-out: " + stats);
        check(director.engine().ambient().stats().voices() == 0, "ambient sounds must end with the world: " + director.engine().ambient().stats());

        testAdvancementAfterRejoining(context, save);

        testServers(context);

        // Without menu tracks, BlockSong stops and leaves the menu to vanilla music.
        context.runOnClient(m -> TrackLibrary.get().onResourceManagerReload(ResourceManager.Empty.INSTANCE));
        context.waitTicks(30);
        stats = director.engine().music().stats();
        check(!context.computeOnClient(m -> director.isActive()), "BlockSong must be inactive without a menu track");
        check(stats.voices() == 0, "all voices must be freed after the fade-out: " + stats);
    }

    /** The title screen and the credits play their own tracks, and change right away. */
    private static void testMenuAndCredits(ClientGameTestContext context) {
        MusicEngine.Channel music = MusicDirector.get().engine().music();
        // The gametest profile sets the music slider to 0.
        context.runOnClient(m -> m.options.getSoundSourceOptionInstance(SoundSource.MUSIC).set(1.0));
        context.waitTicks(20);
        check(currentTrack(context).equals("blocksong_test:menu"), "the menu track must play on the title screen, got " + currentTrack(context));
        MusicEngine.Stats stats = music.stats();
        log("title screen: " + stats);
        check(stats.peak() > 0.01f, "menu music must be audible: " + stats);

        context.setScreen(() -> new WinScreen(false, () -> { }));
        context.waitTicks(3); // well below the delay for changes within a world
        check(currentTrack(context).equals("blocksong_test:credits"), "the credits track must play during the credits, got " + currentTrack(context));
        context.waitTicks(20);
        stats = music.stats();
        log("credits: " + stats);
        check(stats.song().equals("blocksong_test:high") && stats.voices() == 1, "only the credits music may play: " + stats);
        check(!context.computeOnClient(TestVersion::isVanillaMusicPlaying), "vanilla music must not play");

        context.setScreen(TitleScreen::new);
        context.waitTicks(3);
        check(currentTrack(context).equals("blocksong_test:menu"), "the menu track must return after the credits, got " + currentTrack(context));
    }

    /** The 'before_dragon' test track plays until the player has the advancement. */
    private static void testAdvancement(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
        check(currentTrack(context).equals("blocksong_test:before_dragon"), "the track for players without the advancement must play, got " + currentTrack(context));
        singleplayer.getServer().runCommand("advancement grant @a only minecraft:end/kill_dragon");
        context.waitTicks(MusicDirector.SWITCH_DELAY_TICKS + 2 * MusicDirector.EVAL_INTERVAL_TICKS + 15);
        String eval = context.computeOnClient(m -> text(BlockSongDebug.eval(m, "advancement('end/kill_dragon')")));
        check(eval.endsWith("= true"), "the completed advancement must be known, got: " + eval);
        eval = context.computeOnClient(m -> text(BlockSongDebug.eval(m, "advancement('story/enter_the_end') || advancement('no/such_thing')")));
        check(eval.endsWith("= false"), "other advancements must not count, got: " + eval);
    }

    /** Advancements arrive a moment after joining; a track that depends on them must not start by mistake. */
    private static void testAdvancementAfterRejoining(ClientGameTestContext context, TestWorldSave save) {
        Set<String> chosen = ConcurrentHashMap.newKeySet();
        TestVersion.onClientTick(m -> {
            TrackDefinition track = MusicDirector.get().currentTrack();
            if (track != null) {
                chosen.add(track.id());
            }
        });
        try (TestSingleplayerContext singleplayer = save.open()) {
            singleplayer.getConnection().waitForChunksDownload();
            context.waitTicks(60);
            log("tracks chosen while rejoining: " + chosen);
            check(!chosen.contains("blocksong_test:before_dragon"), "the track must not start before the advancements are known: " + chosen);
            check(!currentTrack(context).equals("blocksong_test:menu"), "menu music must end in the world");
        }
        context.waitTicks(20);
    }

    /** A jukebox pauses the music; taking the disc out brings it back. */
    private static void testJukebox(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
        MusicDirector director = MusicDirector.get();
        context.runOnClient(m -> m.options.getSoundSourceOptionInstance(SoundSource.RECORDS).set(1.0));
        String atPlayer = "execute as @a at @s run ";
        singleplayer.getServer().runCommand(atPlayer + "setblock ~2 ~ ~ jukebox");
        singleplayer.getServer().runCommand(atPlayer + "item replace block ~2 ~ ~ container.0 with music_disc_cat");
        context.waitTicks(50);
        MusicEngine.Stats stats = director.engine().music().stats();
        log("next to a jukebox: " + stats);
        check(context.computeOnClient(m -> director.isJukeboxPlaying()), "the playing jukebox must be detected");
        check(stats.frozen() && stats.peak() == 0f && stats.voices() == 1, "the track must be paused, not stopped: " + stats);
        check(context.computeOnClient(m -> text(BlockSongDebug.status(m))).contains("a jukebox is playing nearby"), "/blocksong status must explain the silence");

        // With no BlockSong track, vanilla music has to give way instead: a playing song fades out (or just stops, in versions that cannot fade it).
        context.runOnClient(m -> TrackLibrary.get().onResourceManagerReload(ResourceManager.Empty.INSTANCE));
        context.waitTicks(10);
        check(!context.computeOnClient(m -> director.isActive()) && director.engine().music().stats().voices() == 0,
                "a track that ends while paused must be freed: " + director.engine().music().stats());
        context.runOnClient(m -> {
            m.getMusicManager().startPlaying(Musics.GAME);
            check(TestVersion.isVanillaMusicPlaying(m), "vanilla music must have started");
        });
        context.waitTicks(320);
        check(!context.computeOnClient(TestVersion::isVanillaMusicPlaying), "vanilla music must end next to a jukebox");
        check(context.computeOnClient(m -> director.isJukeboxPlaying()), "the jukebox must still be playing");
        context.runOnClient(m -> TrackLibrary.get().onResourceManagerReload(m.getResourceManager()));
        context.waitTicks(20);
        stats = director.engine().music().stats();
        check(stats.frozen() && stats.peak() == 0f && stats.voices() == 1, "a track chosen next to a jukebox must wait for it to end: " + stats);

        // Out of range it doesn't matter; back in range it does.
        singleplayer.getServer().runCommand("execute as @a at @s run tp @s ~70 ~ ~");
        context.waitTicks(60);
        stats = director.engine().music().stats();
        check(!stats.frozen() && stats.peak() > 0.01f, "a jukebox out of range must not pause the music: " + stats);
        singleplayer.getServer().runCommand("execute as @a at @s run tp @s ~-70 ~ ~");
        context.waitTicks(50);
        check(director.engine().music().stats().frozen(), "coming back must pause the music again: " + director.engine().music().stats());

        singleplayer.getServer().runCommand(atPlayer + "item replace block ~2 ~ ~ container.0 with air");
        context.waitTicks(60);
        stats = director.engine().music().stats();
        log("jukebox stopped: " + stats);
        check(!stats.frozen() && stats.peak() > 0.01f && stats.voices() == 1, "the music must resume after the jukebox: " + stats);
    }

    /** Conditions that read the game differently in each version: weather, entities and boss bars. */
    private static void testEnvironment(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
        String nothing = "!raining && !rain_here && !snow_here && !entity_nearby('skeleton_horse', 16) && !boss_active";
        checkTrue(context, nothing);
        singleplayer.getServer().runCommand("weather rain");
        singleplayer.getServer().runCommand("execute as @a at @s run summon skeleton_horse ~3 ~ ~ {NoAI:1b}");
        singleplayer.getServer().runCommand("bossbar add blocksong:test \"Test\"");
        singleplayer.getServer().runCommand("bossbar set blocksong:test players @a");
        context.waitTicks(60); // rain starts slowly
        checkTrue(context, "raining && rain_here && !snow_here && is_night");
        checkTrue(context, "entity_nearby('skeleton_horse', 16) && entity_count('#undead', 16) == 1 && !entity_nearby('cow', 16)");
        checkTrue(context, "boss_active && !boss_music");
        checkTrue(context, "time == 18000 && in_biome('plains') && sky_visible && structures_known && !in_structure('#village')");
        singleplayer.getServer().runCommand("weather clear");
        singleplayer.getServer().runCommand("kill @e[type=skeleton_horse]");
        singleplayer.getServer().runCommand("bossbar remove blocksong:test");
        context.waitTicks(120);
        checkTrue(context, nothing);
    }

    private static void checkTrue(ClientGameTestContext context, String expression) {
        String eval = context.computeOnClient(m -> text(BlockSongDebug.eval(m, expression)));
        check(eval.endsWith("= true"), "must be true, got: " + eval);
    }

    /** Layers change their volume without a restart; ambient tracks play over the music and pause with the game. */
    private static void testLayersAndAmbient(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
        MusicDirector director = MusicDirector.get();
        MusicEngine.Channel ambient = director.engine().ambient();
        context.runOnClient(m -> m.options.getSoundSourceOptionInstance(SoundSource.AMBIENT).set(1.0));
        String atPlayer = "execute as @a at @s run ";
        singleplayer.getServer().runCommand(atPlayer + "setblock ~ ~-1 ~ emerald_block");
        context.waitTicks(MusicDirector.SWITCH_DELAY_TICKS + 2 * MusicDirector.EVAL_INTERVAL_TICKS + 15);
        check(currentTrack(context).equals("blocksong_test:layers"), "the 'layers' test track must play, got " + currentTrack(context));
        checkLevels(context, 1f, 0f);
        MusicDirector.LoadInfo load = context.computeOnClient(m -> director.performance().lastLoad());
        singleplayer.getServer().runCommand(atPlayer + "setblock ~3 ~ ~ redstone_block");
        context.waitTicks(15);
        checkLevels(context, 1f, 1f);
        MusicEngine.Stats stats = director.engine().music().stats();
        log("two layers: " + stats);
        check(stats.voices() == 2 && load == context.computeOnClient(m -> director.performance().lastLoad()), "changing a layer must not restart the music: " + stats);
        String status = context.computeOnClient(m -> text(BlockSongDebug.status(m)));
        check(status.contains("100 % blocksong:example/cave  block_nearby('redstone_block', 8)"), "/blocksong status must show the layers: " + status);

        // The examples pack has crickets at night.
        check(ambientTracks(context).equals(List.of("blocksong:night_crickets")) && ambient.stats().voices() == 1,
                "the example crickets must be heard at night: " + ambientTracks(context) + " " + ambient.stats());
        singleplayer.getServer().runCommand(atPlayer + "setblock ~4 ~ ~ lapis_block");
        context.waitTicks(20);
        List<String> playing = ambientTracks(context);
        stats = ambient.stats();
        log("ambient: " + playing + " " + stats + String.format(", audio thread %.2f %%", director.engine().load() * 100));
        check(playing.equals(List.of("blocksong:night_crickets", "blocksong_test:ambient_calls", "blocksong_test:ambient_loop")), "all ambient tracks must play: " + playing);
        check(stats.voices() >= 3 && stats.peak() > 0.01f, "ambient sounds must be audible: " + stats);
        check(currentTrack(context).equals("blocksong_test:layers") && director.engine().music().stats().voices() == 2, "ambient tracks must not touch the music");

        context.setScreen(() -> new PauseScreen(true));
        context.waitTicks(15);
        check(ambient.stats().frozen() && ambient.stats().voices() >= 3, "ambient sounds must pause with the game: " + ambient.stats());
        check(!director.engine().music().stats().frozen() && director.engine().music().stats().peak() > 0.01f, "music must go on in the pause menu");
        context.setScreen(() -> null);
        context.waitTicks(15);
        check(!ambient.stats().frozen() && ambient.stats().peak() > 0.01f, "ambient sounds must go on after the pause: " + ambient.stats());

        singleplayer.getServer().runCommand(atPlayer + "setblock ~4 ~ ~ air");
        singleplayer.getServer().runCommand(atPlayer + "setblock ~3 ~ ~ air");
        context.waitTicks(MusicDirector.SWITCH_DELAY_TICKS + 2 * MusicDirector.EVAL_INTERVAL_TICKS + 20);
        check(ambient.stats().voices() == 1, "ambient sounds must end with their condition, except for the crickets: " + ambient.stats());
        checkLevels(context, 1f, 0f);
        singleplayer.getServer().runCommand(atPlayer + "setblock ~ ~-1 ~ grass_block");
    }

    private static List<String> ambientTracks(ClientGameTestContext context) {
        return context.computeOnClient(m -> MusicDirector.get().ambientTracks().stream().map(TrackDefinition::id).sorted().toList());
    }

    private static void checkLevels(ClientGameTestContext context, float first, float second) {
        float[][] levels = context.computeOnClient(m -> MusicDirector.get().currentLevels());
        check(Arrays.deepEquals(levels, new float[][]{{first, second}}), "layer volumes must be " + first + " and " + second + ", got " + Arrays.deepToString(levels));
    }

    /**
     * Block conditions. The 'heavy_blocks' test track never plays, but keeps searching for very common blocks
     * within the largest radius all the time, so every performance check of this test includes that.
     */
    private static void testBlocks(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
        MusicDirector director = MusicDirector.get();
        String atPlayer = "execute as @a at @s run ";
        int switchTicks = MusicDirector.SWITCH_DELAY_TICKS + 2 * MusicDirector.EVAL_INTERVAL_TICKS + 10;

        // A portal that appears is noticed, and so is its end.
        singleplayer.getServer().runCommand(atPlayer + "setblock ~5 ~ ~ end_portal");
        context.waitTicks(switchTicks);
        check(currentTrack(context).equals("blocksong_test:portal"), "the 'portal' track must play next to a portal, got " + currentTrack(context));
        singleplayer.getServer().runCommand(atPlayer + "setblock ~5 ~ ~ air");
        context.waitTicks(switchTicks);
        check(!currentTrack(context).equals("blocksong_test:portal"), "the 'portal' track must end without the portal");

        singleplayer.getServer().runCommand(atPlayer + "setblock ~ ~-1 ~ gold_block");
        context.waitTicks(5);
        String eval = context.computeOnClient(m -> text(BlockSongDebug.eval(m, "standing_on('gold_block') && !standing_on('stone', '#dirt')")));
        check(eval.endsWith("= true"), "standing_on must see the gold block, got: " + eval);

        // Remembered blocks must equal the world after many changes, in new chunks, and while moving.
        checkCounts(context, "at first");
        for (int x : new int[]{-32, 0}) {
            for (int z : new int[]{-32, 0}) {
                String area = "~" + x + " ~4 ~" + z + " ~" + (x + 31);
                singleplayer.getServer().runCommand(atPlayer + "fill " + area + " ~30 ~" + (z + 31) + " stone");
                singleplayer.getServer().runCommand(atPlayer + "fill " + area + " ~4 ~" + (z + 31) + " dirt");
                singleplayer.getServer().runCommand(atPlayer + "fill " + area + " ~20 ~" + (z + 31) + " air replace dirt");
            }
        }
        context.waitTicks(10);
        checkCounts(context, "after filling 100 000 blocks");
        for (int i = 0; i < 20; i++) {
            singleplayer.getServer().runCommand(atPlayer + "tp @s ~5 ~ ~3");
            context.waitTicks(5);
        }
        MusicDirector.Performance moving = context.computeOnClient(m -> director.performance());
        log("moving 23 blocks/s: " + moving.tick() + ", conditions " + moving.evaluation() + ", " + director.blocks().stats());
        check(moving.tick().avgMicros() < 300, "searching blocks must stay cheap while moving: " + moving.tick());
        checkCounts(context, "after moving");
        singleplayer.getServer().runCommand(atPlayer + "tp @s ~400 ~ ~");
        singleplayer.getConnection().waitForChunksDownload();
        context.waitTicks(20);
        checkCounts(context, "after teleporting");
        String status = context.computeOnClient(m -> text(BlockSongDebug.status(m)));
        check(status.contains("Block search: "), "/blocksong status must show the block search: " + status);
    }

    /** Compares the block scanner with counting every block. */
    private static void checkCounts(ClientGameTestContext context, String when) {
        context.runOnClient(m -> {
            BlockScanner scanner = MusicDirector.get().blocks();
            BlockPos feet = m.player.blockPosition();
            StringBuilder counts = new StringBuilder();
            for (String name : List.of("stone", "#dirt", "air", "end_portal")) {
                IdPattern pattern = IdPattern.parse(name);
                Predicate<BlockState> matcher = BlockScanner.matcher(pattern);
                for (int radius : new int[]{32, 7}) {
                    int expected = 0;
                    for (BlockPos pos : BlockPos.betweenClosed(feet.offset(-radius, -radius, -radius), feet.offset(radius, radius, radius))) {
                        if (pos.distSqr(feet) <= radius * radius && !m.level.isOutsideBuildHeight(pos) && matcher.test(m.level.getBlockState(pos))) {
                            expected++;
                        }
                    }
                    int actual = scanner.count(m.level, pattern, feet, radius, true);
                    check(actual == expected, when + ": " + name + " within " + radius + " must be " + expected + ", got " + actual);
                    counts.append(' ').append(name).append('@').append(radius).append('=').append(actual);
                }
            }
            log("blocks " + when + ":" + counts);
        });
    }

    /** The 'songs' test track: two songs of 2 s take turns with 1 s of silence between them. */
    private static void testSongsWithDelay(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
        MusicEngine.Channel music = MusicDirector.get().engine().music();
        singleplayer.getServer().runCommand("time set 1000");
        context.waitTicks(MusicDirector.SWITCH_DELAY_TICKS + 2 * MusicDirector.EVAL_INTERVAL_TICKS + 10);
        check(currentTrack(context).equals("blocksong_test:songs"), "the 'songs' test track must play, got " + currentTrack(context));

        List<String> heard = new ArrayList<>(); // song names and "" for silence, without repeats
        boolean gapShown = false;
        for (int tick = 0; tick < 160; tick++) {
            String song = music.stats().song();
            if (heard.isEmpty() || !heard.getLast().equals(song)) {
                heard.add(song);
            }
            if (!gapShown && music.stats().gapSeconds() > 0.5f) {
                gapShown = context.computeOnClient(m -> text(BlockSongDebug.status(m))).contains("(loop_delay)");
            }
            context.waitTick();
        }
        log("songs heard in 8 s: " + heard);
        check(gapShown, "/blocksong status must explain the silence between songs");
        check(heard.size() >= 5, "3 s per song and silence must give at least 5 changes in 8 s: " + heard);
        for (int i = 2; i < heard.size(); i++) {
            boolean silence = heard.get(i).isEmpty();
            check(silence != heard.get(i - 1).isEmpty(), "songs and silence must take turns: " + heard);
            check(silence || !heard.get(i).equals(heard.get(i - 2)), "the two songs must take turns: " + heard);
        }
        MusicEngine.Stats stats = music.stats();
        check(stats.underruns() == 0, "changing songs must not interrupt the output: " + stats);
        check(stats.voices() <= 2, "finished songs must be freed: " + stats);
    }

    /** A song plays on if the next track has it too, unless that track sets "restart". */
    private static void testSharedSongs(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
        MusicDirector director = MusicDirector.get();
        MusicEngine.Channel music = director.engine().music();
        singleplayer.getServer().runCommand("time set noon");
        context.waitTicks(MusicDirector.SWITCH_DELAY_TICKS + 2 * MusicDirector.EVAL_INTERVAL_TICKS + 20);
        check(currentTrack(context).equals("blocksong_test:always"), "the 'always' track must play at noon, got " + currentTrack(context));
        MusicDirector.LoadInfo load = lastLoad(context);

        // The same loop, only quieter.
        standOn(context, singleplayer, "iron_block", "blocksong_test:shared_loop");
        check(lastLoad(context) == load && music.stats().voices() == 1, "the same song must play on: " + music.stats());
        check(context.computeOnClient(m -> director.currentLevels())[0][0] == 0.5f, "the volume must be the new track's");

        // One of several songs: plays to its end, then the new track goes on with another one.
        standOn(context, singleplayer, "copper_block", "blocksong_test:shared_list");
        check(music.stats().song().equals("blocksong:example/day"), "the song must play on: " + music.stats());
        List<String> heard = new ArrayList<>();
        for (int tick = 0; tick < 300 && !heard.contains("blocksong:example/night"); tick++) {
            String song = music.stats().song();
            if (heard.isEmpty() || !heard.getLast().equals(song)) {
                heard.add(song);
            }
            context.waitTick();
        }
        log("shared song and the one after it: " + heard);
        check(heard.equals(List.of("blocksong:example/day", "blocksong:example/night")), "the new track's other song must follow without a gap: " + heard);
        load = lastLoad(context);
        check(load.trackId().equals("blocksong_test:shared_list"), "the new track must have chosen the next song: " + load);

        // Back to a loop that doesn't have this song: a normal crossfade.
        standOn(context, singleplayer, "iron_block", "blocksong_test:shared_loop");
        check(lastLoad(context) != load && music.stats().song().equals("blocksong:example/day"), "another song must replace this one: " + music.stats());
        load = lastLoad(context);

        // The same loop again, but this track wants it from the beginning.
        standOn(context, singleplayer, "coal_block", "blocksong_test:shared_restart");
        check(lastLoad(context) != load && lastLoad(context).trackId().equals("blocksong_test:shared_restart"), "\"restart\" must start a song from the beginning");
        MusicEngine.Stats stats = music.stats();
        log("after sharing songs: " + stats);
        check(stats.voices() == 1 && stats.underruns() == 0 && stats.peak() > 0.01f, "exactly one song must be left: " + stats);
        singleplayer.getServer().runCommand("execute as @a at @s run setblock ~ ~-1 ~ grass_block");
    }

    /** Loops jump to a point in the middle of a file; the audio there must be the same as when played from the start. */
    private static void testSeeking(ClientGameTestContext context, String namespace, String file) {
        String result = context.computeOnClient(m -> {
            try (InputStream in = m.getResourceManager().getResource(Identifier.fromNamespaceAndPath(namespace, file)).orElseThrow().open();
                 OggDecoder decoder = OggDecoder.open(in.readAllBytes())) {
                int length = (int) decoder.lengthFrames();
                float[] all = new float[2 * length];
                float[] part = new float[2 * 1000];
                for (int position = 0; position < length; ) {
                    int read = decoder.read(part, 1000);
                    check(read > 0, file + " must have " + length + " frames, but ends after " + position);
                    System.arraycopy(part, 0, all, 2 * position, 2 * read);
                    position += read;
                }
                float worst = 0f;
                long nanos = 0;
                int seeks = 0;
                for (int target = 0; target < length - 1; target += seeks < 5 ? 1 : 7919, seeks++) {
                    long start = System.nanoTime();
                    long reached = decoder.seek(target);
                    int read = decoder.read(part, 1000);
                    nanos = Math.max(nanos, System.nanoTime() - start);
                    check(reached == target && read == Math.min(1000, length - target), file + ": seeking to " + target + " led to " + reached + ", read " + read);
                    for (int i = 0; i < 2 * read; i++) {
                        worst = Math.max(worst, Math.abs(part[i] - all[2 * target + i]));
                    }
                }
                check(worst < 1e-4f, file + ": the audio after seeking differs by " + worst);
                return file + ": " + seeks + " seeks, difference " + worst + ", slowest " + nanos / 1000 + " us";
            } catch (IOException e) {
                throw new AssertionError(e);
            }
        });
        log(result);
    }

    /** The test song has 1 s each of a medium, a quiet and a loud tone and of silence, so the level tells what is playing. */
    private static void testLoopPoints(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
        standOn(context, singleplayer, "gold_block", "blocksong_test:loop_points");
        context.waitTicks(20); // until the intro is over
        MusicDirector.LoadInfo load = lastLoad(context);
        float[] quiet = levels(context, 80);
        check(quiet[0] > 0.005f && quiet[1] < 1.3f * quiet[0], "only the quiet part between the loop points may be heard: " + Arrays.toString(quiet));

        // The same song in a track without loop points: plays on, now all of it.
        standOn(context, singleplayer, "netherite_block", "blocksong_test:no_loop_points");
        float[] whole = levels(context, 100);
        check(whole[0] < 0.1f * quiet[0] && whole[1] > 4f * quiet[1], "the whole song must be heard: " + Arrays.toString(whole));

        // That track gets loop points from a reload, as when its author changes the file and presses F3+T.
        String changed = """
                {"priority": 10010, "when": "standing_on('netherite_block')", "music": "blocksong_test:intro", "loop_start": 2000, "loop_end": 3000}""";
        context.runOnClient(m -> TrackLibrary.get().onResourceManagerReload(
                withFile(m.getResourceManager(), "blocksong/tracks/no_loop_points.json", changed)));
        context.waitTicks(80);
        float[] loud = levels(context, 80);
        check(loud[0] > 4f * quiet[1] && loud[1] < 1.3f * loud[0], "only the loud part may be heard after the reload: " + Arrays.toString(loud));
        MusicEngine.Stats stats = MusicDirector.get().engine().music().stats();
        log("loop points: quiet " + Arrays.toString(quiet) + ", whole " + Arrays.toString(whole) + ", loud " + Arrays.toString(loud) + ", " + stats);
        check(lastLoad(context) == load && stats.voices() == 1 && stats.underruns() == 0, "the song must not have been interrupted: " + stats);

        context.runOnClient(m -> TrackLibrary.get().onResourceManagerReload(m.getResourceManager()));
        singleplayer.getServer().runCommand("execute as @a at @s run setblock ~ ~-1 ~ grass_block");
    }

    /** The lowest and the highest level of the music during the next ticks. */
    private static float[] levels(ClientGameTestContext context, int ticks) {
        float[] range = {Float.MAX_VALUE, 0f};
        for (int tick = 0; tick < ticks; tick++) {
            float peak = MusicDirector.get().engine().music().stats().peak();
            range[0] = Math.min(range[0], peak);
            range[1] = Math.max(range[1], peak);
            context.waitTick();
        }
        return range;
    }

    /** The resource packs with other content in one track file of the test. */
    private static ResourceManager withFile(ResourceManager resources, String path, String content) {
        return (ResourceManager) Proxy.newProxyInstance(ResourceManager.class.getClassLoader(), new Class<?>[]{ResourceManager.class}, (proxy, method, args) -> {
            if (method.getName().equals("listResources")) {
                Map<Identifier, Resource> files = new HashMap<>(resources.listResources((String) args[0], id -> id.getPath().endsWith(".json")));
                Resource old = files.get(Identifier.fromNamespaceAndPath("blocksong_test", path));
                files.put(Identifier.fromNamespaceAndPath("blocksong_test", path),
                        new Resource(old.source(), () -> new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8))));
                return files;
            }
            return method.invoke(resources, args);
        });
    }

    private static void standOn(ClientGameTestContext context, TestSingleplayerContext singleplayer, String block, String track) {
        singleplayer.getServer().runCommand("execute as @a at @s run setblock ~ ~-1 ~ " + block);
        context.waitTicks(MusicDirector.SWITCH_DELAY_TICKS + 2 * MusicDirector.EVAL_INTERVAL_TICKS + 20);
        check(currentTrack(context).equals(track), "the track for " + block + " must play, got " + currentTrack(context));
        check(!context.computeOnClient(m -> MusicDirector.get().isLoading()), "the switch must be done");
    }

    private static MusicDirector.LoadInfo lastLoad(ClientGameTestContext context) {
        return context.computeOnClient(m -> MusicDirector.get().performance().lastLoad());
    }

    /** The server must hardly notice BlockSong: a check costs next to nothing, also when the player enters another chunk every time. */
    private static void testServerCost(TestSingleplayerContext singleplayer) {
        singleplayer.getServer().runOnServer(server -> {
            ServerPlayer player = server.getPlayerList().getPlayers().get(0);
            int age = player.tickCount;
            double x = player.getX();
            double[] micros = new double[2];
            for (int moving = 0; moving < 2; moving++) {
                int checks = 50_000;
                long start = 0;
                for (int i = -checks; i < checks; i++) { // the first half lets Java optimize the code
                    if (i == 0) {
                        start = System.nanoTime();
                    }
                    player.tickCount = 0; // a check is due
                    player.setPosRaw(x + (moving == 1 && i % 2 == 0 ? 16 : 0), player.getY(), player.getZ());
                    StructureSender.tick(server);
                }
                micros[moving] = (System.nanoTime() - start) / 1000.0 / checks;
            }
            player.setPosRaw(x, player.getY(), player.getZ());
            player.tickCount = age;
            log("server cost per check: standing " + micros[0] + " us, entering another chunk " + micros[1] + " us");
            check(micros[0] < 5 && micros[1] < 20, "checking for structures must stay cheap: " + Arrays.toString(micros));
        });
    }

    /** Structures on dedicated servers: known if the server has BlockSong too, otherwise everything else still works. */
    private static void testServers(ClientGameTestContext context) {
        try (TestServer with = new TestServer(true); TestServer without = new TestServer(false)) {
            connect(context, with);
            testStructures(context, with);
            disconnect(context);
            check(!structures(context).available(), "structures of a server must be forgotten after leaving it");

            connect(context, without);
            context.waitTicks(3 * StructureSender.INTERVAL_TICKS);
            checkTrue(context, "!structures_known && !in_structure('#village') && in_dimension('overworld')");
            MusicEngine.Stats stats = MusicDirector.get().engine().music().stats();
            check(currentTrack(context).startsWith("blocksong_test:") && stats.voices() == 1 && stats.peak() > 0.01f,
                    "music must play on a server without BlockSong, got " + currentTrack(context) + ", " + stats);
            disconnect(context);

            with.close();
            List<String> classes = with.blockSongClasses();
            log("classes loaded by the server: " + classes);
            check(classes.contains("structures.StructureSender"), "the server must have run BlockSong: " + classes);
            check(classes.stream().allMatch(c -> c.matches("BlockSong|(fabric|neoforge)\\.\\w+|platform\\.\\w+|structures\\.[\\w$]+|version\\.ServerGame")
                    && !c.endsWith("Client")), "the server must only run the part for structures: " + classes);
            without.close();
            check(without.blockSongClasses().isEmpty(), "this server must not have BlockSong: " + without.blockSongClasses());
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    /** Compares what the client knows with what the server's own commands say, in and around a village. */
    private static void testStructures(ClientGameTestContext context, TestServer server) {
        waitFor(context, server, "structure data", () -> structures(context).available());
        checkTrue(context, "structures_known && !in_structure('#village')");

        int output = server.run("locate structure #minecraft:village");
        Matcher village = waitForOutput(context, server, output, Pattern.compile("\\[(-?\\d+), ~, (-?\\d+)]"));
        int centerX = Integer.parseInt(village.group(1));
        int centerZ = Integer.parseInt(village.group(2));
        teleport(context, server, "overworld", centerX, centerZ);
        waitFor(context, server, "the village", () -> context.computeOnClient(m -> m.level.hasChunkAt(new BlockPos(centerX, -60, centerZ))));
        context.waitTicks(40);

        List<int[]> inside = new ArrayList<>();
        List<int[]> outside = new ArrayList<>();
        for (int dx = -40; dx <= 40; dx += 8) {
            for (int dz = -40; dz <= 40; dz += 8) {
                (isInVillage(context, server, centerX + dx, centerZ + dz) ? inside : outside).add(new int[]{centerX + dx, centerZ + dz});
            }
        }
        log("village at " + centerX + ", " + centerZ + ": " + inside.size() + " positions inside, " + outside.size() + " outside");
        check(inside.size() >= 4 && outside.size() >= 4, "the test needs positions inside and outside");
        for (int i = 0; i < 4; i++) {
            for (List<int[]> positions : List.of(inside, outside)) {
                int[] pos = positions.get(i * (positions.size() - 1) / 3);
                teleport(context, server, "overworld", pos[0], pos[1]);
                checkTrue(context, (positions == inside ? "" : "!") + "in_structure('#village') && structures_known");
            }
        }

        // Nothing is sent as long as nothing changes, whether the player moves or not.
        StructureTracker.Snapshot before = structures(context);
        for (int i = 0; i < 3; i++) {
            teleport(context, server, "overworld", outside.get(i)[0], outside.get(i)[1]);
        }
        check(structures(context) == before, "the server must not repeat itself");

        // Music follows, and other dimensions and a new life are noticed.
        int[] home = inside.get(inside.size() / 2);
        teleport(context, server, "overworld", home[0], home[1]);
        check(structures(context).ids().stream().anyMatch(id -> id.startsWith("minecraft:village_")), "ids must be known too: " + structures(context));
        context.waitTicks(MusicDirector.SWITCH_DELAY_TICKS + 2 * MusicDirector.EVAL_INTERVAL_TICKS);
        check(currentTrack(context).equals("blocksong_test:village"), "the village's music must play, got " + currentTrack(context));
        teleport(context, server, "the_nether", home[0], home[1]);
        checkTrue(context, "in_dimension('the_nether') && structures_known && !in_structure('#village')");
        teleport(context, server, "overworld", home[0], home[1]);
        checkTrue(context, "in_structure('#village')");
        server.run("gamemode survival @a");
        server.run("kill @a");
        waitFor(context, server, "death", () -> context.computeOnClient(m -> m.player.isDeadOrDying()));
        context.waitTicks(5);
        context.runOnClient(m -> m.player.respawn());
        waitFor(context, server, "respawning", () -> context.computeOnClient(m -> m.player.isAlive() && Math.abs(m.player.getX() - home[0]) > 100));
        context.waitTicks(StructureSender.INTERVAL_TICKS + 10);
        checkTrue(context, "structures_known && !in_structure('#village')");
    }

    private static boolean isInVillage(ClientGameTestContext context, TestServer server, int x, int z) {
        String condition = "execute in overworld positioned " + x + " -60 " + z
                + " %s predicate {condition:\"location_check\",predicate:{structures:\"#minecraft:village\"}} run say %s " + x + " " + z;
        int output = server.run(condition.formatted("if", "inside"));
        server.run(condition.formatted("unless", "outside"));
        return waitForOutput(context, server, output, Pattern.compile("(inside|outside) " + x + " " + z + "$")).group(1).equals("inside");
    }

    /** Leaves the server time to notice the new position. */
    private static void teleport(ClientGameTestContext context, TestServer server, String dimension, int x, int z) {
        server.run("execute in " + dimension + " run tp @a " + x + ".5 -60 " + z + ".5");
        waitFor(context, server, "the teleport", () -> context.computeOnClient(m -> m.player.blockPosition().getX() == x
                && m.player.blockPosition().getZ() == z && m.level.dimension().identifier().getPath().equals(dimension)));
        context.waitTicks(StructureSender.INTERVAL_TICKS + 15);
    }

    private static StructureTracker.Snapshot structures(ClientGameTestContext context) {
        return context.computeOnClient(m -> MusicDirector.get().structures().snapshot());
    }

    private static void connect(ClientGameTestContext context, TestServer server) {
        waitFor(context, server, "the server to start", server::isReady);
        context.runOnClient(m -> ConnectScreen.startConnecting(new TitleScreen(), m, ServerAddress.parseString(server.address),
                new ServerData("BlockSong test", server.address, ServerData.Type.OTHER), false, null));
        waitFor(context, server, "the world", () -> context.computeOnClient(m -> m.level != null && m.player != null && Game.screen(m) == null));
    }

    private static void disconnect(ClientGameTestContext context) {
        context.runOnClient(TestVersion::disconnect);
        context.waitTicks(20);
        context.setScreen(TitleScreen::new);
        context.waitTicks(20);
    }

    private static Matcher waitForOutput(ClientGameTestContext context, TestServer server, int position, Pattern pattern) {
        waitFor(context, server, "'" + pattern + "' in the server's output", () -> server.find(position, pattern) != null);
        return server.find(position, pattern);
    }

    private static void waitFor(ClientGameTestContext context, TestServer server, String what, BooleanSupplier condition) {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
        while (!condition.getAsBoolean()) {
            check(server.isAlive() && System.nanoTime() < end, "no " + what + "; the server says:\n" + server.tail());
            context.waitTick();
        }
    }

    /** The unfocused_volume setting applies only while the window is in the background. */
    private static void testWindowInBackground(ClientGameTestContext context) {
        MusicEngine.Channel music = MusicDirector.get().engine().music();
        BlockSongConfig before = context.computeOnClient(m -> ConfigManager.get());
        boolean pauseOnLostFocus = context.computeOnClient(m -> m.options.pauseOnLostFocus);
        context.runOnClient(m -> {
            m.options.pauseOnLostFocus = false;
            BlockSongDebug.setUnfocusedVolume(0f);
        });
        setFocused(context, false);
        context.waitTicks(30);
        MusicEngine.Stats stats = music.stats();
        log("window in background: " + stats);
        check(stats.peak() == 0f && !stats.frozen(), "the music must be muted in the background: " + stats);
        setFocused(context, true);
        context.waitTicks(30);
        stats = music.stats();
        log("window focused again: " + stats);
        check(stats.peak() > 0.01f, "the music must come back with the window: " + stats);
        context.runOnClient(m -> {
            m.options.pauseOnLostFocus = pauseOnLostFocus;
            ConfigManager.set(before);
        });
    }

    private static void setFocused(ClientGameTestContext context, boolean focused) {
        context.runOnClient(m -> {
            TestVersion.setWindowFocused(m, focused);
            check(m.isWindowActive() == focused, "could not simulate the window focus");
        });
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

    private static String text(List<Component> lines) {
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
