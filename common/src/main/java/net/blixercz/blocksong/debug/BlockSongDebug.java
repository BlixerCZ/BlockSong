package net.blixercz.blocksong.debug;

import net.blixercz.blocksong.audio.MusicEngine;
import net.blixercz.blocksong.blocks.BlockScanner;
import net.blixercz.blocksong.config.BlockSongConfig;
import net.blixercz.blocksong.config.ConfigManager;
import net.blixercz.blocksong.music.GameEnvironment;
import net.blixercz.blocksong.music.MusicDirector;
import net.blixercz.blocksong.music.StructureTracker;
import net.blixercz.blocksong.script.TrackDefinition;
import net.blixercz.blocksong.script.TrackLibrary;
import net.blixercz.blocksong.script.expr.Expression;
import net.blixercz.blocksong.script.expr.ExpressionException;
import net.blixercz.blocksong.script.expr.Variable;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Output of the {@code /blocksong} client command, for script authors. Loader-independent: each
 * loader registers the command and prints these lines.
 */
public final class BlockSongDebug {
    private BlockSongDebug() {
    }

    /** {@code /blocksong status}: what plays, engine state, load errors. */
    public static List<Component> status(Minecraft minecraft) {
        MusicDirector director = MusicDirector.get();
        TrackLibrary.Snapshot library = TrackLibrary.get().snapshot();
        MusicEngine.Stats stats = director.engine().music().stats();
        List<Component> lines = new ArrayList<>();
        lines.add(header("status"));

        TrackDefinition current = director.currentTrack();
        lines.add(label("Playing: ").append(current == null
                ? Component.literal("nothing (vanilla music)").withStyle(ChatFormatting.GRAY)
                : Component.literal(current.id()).withStyle(ChatFormatting.GREEN)
                        .append(Component.literal("  priority " + current.priority() + ", pack " + current.source()).withStyle(ChatFormatting.GRAY))));
        if (!stats.song().isEmpty()) {
            lines.add(label("Song: ").append(Component.literal(stats.song()).withStyle(ChatFormatting.WHITE)));
        } else if (stats.gapSeconds() >= 0) {
            lines.add(label("Song: ").append(Component.literal(String.format(Locale.ROOT, "next one in %.0f s (loop_delay)", stats.gapSeconds()))
                    .withStyle(ChatFormatting.YELLOW)));
        }
        if (current != null && current.songs().size() == 1 && current.songs().getFirst().layers().size() > 1 && director.currentLevels().length > 0) {
            lines.add(label("Layers:"));
            List<TrackDefinition.Layer> layers = current.songs().getFirst().layers();
            for (int i = 0; i < layers.size(); i++) {
                lines.add(layerLine(layers.get(i), director.currentLevels()[0][i]));
            }
        }
        List<TrackDefinition> ambient = director.ambientTracks();
        if (!ambient.isEmpty()) {
            lines.add(label("Ambient: ").append(Component.literal(String.join(", ", ambient.stream().map(TrackDefinition::id).toList()))
                    .withStyle(ChatFormatting.GREEN)));
        }
        TrackDefinition pending = director.pendingTrack();
        if (pending != null) {
            lines.add(label("Switching to: ").append(Component.literal(pending.id()).withStyle(ChatFormatting.YELLOW)));
        }
        if (director.isJukeboxPlaying()) {
            lines.add(label("Paused: ").append(Component.literal("a jukebox is playing nearby").withStyle(ChatFormatting.YELLOW)));
        }
        lines.add(label("Volume in background: ").append(Component.literal(format(ConfigManager.get().unfocusedVolume())).withStyle(ChatFormatting.WHITE)));
        lines.add(label("Engine: ").append(Component.literal(String.format(Locale.ROOT, "%s, %d music + %d ambient stream(s), level %.2f, %d underrun(s)",
                stats.outputRunning() ? "running" : "stopped", stats.voices(), director.engine().ambient().stats().voices(), stats.peak(), stats.underruns()))
                .withStyle(ChatFormatting.WHITE)));
        lines.add(label("Audio thread: ").append(Component.literal(String.format(Locale.ROOT, "%.2f %% of one processor core",
                director.engine().load() * 100)).withStyle(ChatFormatting.WHITE)));
        if (director.isLoading()) {
            lines.add(label("Loading: ").append(Component.literal("sound files of " + (current != null ? current.id() : "?")).withStyle(ChatFormatting.YELLOW)));
        }
        MusicDirector.Performance perf = director.performance();
        lines.add(label("Main thread: ").append(Component.literal(String.format(Locale.ROOT,
                "tick avg %.1f µs, max %.1f µs; conditions avg %.1f µs, max %.1f µs (last 10 s)",
                perf.tick().avgMicros(), perf.tick().maxMicros(), perf.evaluation().avgMicros(), perf.evaluation().maxMicros()))
                .withStyle(ChatFormatting.WHITE)));
        if (perf.lastLoad() != null) {
            MusicDirector.LoadInfo load = perf.lastLoad();
            lines.add(label("Last load: ").append(Component.literal(String.format(Locale.ROOT, "%s, %.1f ms, %d kB on '%s'",
                    load.trackId(), load.millis(), load.bytes() / 1024, load.thread())).withStyle(ChatFormatting.WHITE)));
        }
        StructureTracker.Snapshot structures = director.structures().snapshot();
        lines.add(label("Structures: ").append(Component.literal(!structures.available()
                ? "unknown (only servers with BlockSong tell)"
                : structures.ids().isEmpty() ? "none here" : String.join(", ", structures.ids())).withStyle(ChatFormatting.WHITE)));
        BlockScanner.Stats blocks = director.blocks().stats();
        if (blocks.patterns() > 0) {
            lines.add(label("Block search: ").append(Component.literal(String.format(Locale.ROOT, "%d block type(s) or tag(s), %d chunk sections read, %d waiting",
                    blocks.patterns(), blocks.sections(), blocks.waiting())).withStyle(ChatFormatting.WHITE)));
        }
        lines.add(label("Tracks: ").append(Component.literal(library.tracks().size() + " loaded, "
                + library.disabled().size() + " disabled, " + library.errors().size() + " with errors").withStyle(ChatFormatting.WHITE)));
        for (TrackLibrary.LoadError error : library.errors()) {
            lines.add(Component.literal(" ✘ " + error.file()).withStyle(ChatFormatting.RED)
                    .append(Component.literal(" (" + error.pack() + ")").withStyle(ChatFormatting.GRAY)));
            for (String line : error.message().split("\n")) {
                lines.add(Component.literal("   " + line).withStyle(ChatFormatting.GRAY));
            }
        }
        return lines;
    }

    /** {@code /blocksong tracks}: every track, highest priority first, and whether it matches now. */
    public static List<Component> tracks(Minecraft minecraft) {
        if (minecraft.level == null || minecraft.player == null) {
            return List.of(error("Join a world first."));
        }
        MusicDirector director = MusicDirector.get();
        GameEnvironment env = new GameEnvironment(minecraft, director);
        TrackDefinition current = director.currentTrack();
        List<Component> lines = new ArrayList<>();
        lines.add(header("tracks (highest priority first; the first match plays, and all matching ambient ones)"));
        List<String> ambientIds = director.ambientTracks().stream().map(TrackDefinition::id).toList();
        boolean chosen = false;
        for (TrackDefinition track : TrackLibrary.get().snapshot().tracks()) {
            boolean inWorld = track.context() == TrackDefinition.Context.WORLD;
            boolean match = inWorld && director.test(track, env);
            boolean ambient = track.type() == TrackDefinition.Type.AMBIENT;
            boolean playing = ambient ? ambientIds.contains(track.id()) : current != null && current.id().equals(track.id());
            MutableComponent line = Component.literal(match ? " ✔ " : " ✘ ").withStyle(match ? ChatFormatting.GREEN : ChatFormatting.DARK_GRAY)
                    .append(Component.literal(String.format(Locale.ROOT, "%5d ", track.priority())).withStyle(ChatFormatting.GRAY))
                    .append(Component.literal(track.id()).withStyle(playing ? ChatFormatting.GREEN : match && !chosen && !ambient ? ChatFormatting.YELLOW : ChatFormatting.WHITE));
            if (ambient) {
                line.append(Component.literal("  ambient").withStyle(ChatFormatting.DARK_AQUA));
            }
            if (playing) {
                line.append(Component.literal("  ♪ playing").withStyle(ChatFormatting.GREEN));
            }
            lines.add(line);
            lines.add(Component.literal("         " + (inWorld ? track.when().source() : "context: " + track.context().scriptName())).withStyle(ChatFormatting.DARK_GRAY));
            chosen |= match && !ambient;
        }
        if (lines.size() == 1) {
            lines.add(Component.literal("No tracks loaded.").withStyle(ChatFormatting.GRAY));
        }
        return lines;
    }

    /** {@code /blocksong vars}: the current value of every variable. */
    public static List<Component> vars(Minecraft minecraft) {
        if (minecraft.level == null || minecraft.player == null) {
            return List.of(error("Join a world first."));
        }
        GameEnvironment env = new GameEnvironment(minecraft, MusicDirector.get());
        List<Component> lines = new ArrayList<>();
        lines.add(header("variables"));
        for (Variable v : Variable.values()) {
            Object value = switch (v.type()) {
                case BOOLEAN -> env.flag(v);
                case NUMBER -> format(env.number(v));
                case STRING -> "'" + env.text(v) + "'";
            };
            lines.add(Component.literal(" " + v.scriptName() + " = ").withStyle(ChatFormatting.GRAY)
                    .append(Component.literal(String.valueOf(value)).withStyle(valueColor(value))));
        }
        return lines;
    }

    /** {@code /blocksong eval <expression>}: evaluates an expression right now. */
    public static List<Component> eval(Minecraft minecraft, String source) {
        Expression expression;
        try {
            expression = Expression.compile(source);
        } catch (ExpressionException e) {
            List<Component> lines = new ArrayList<>();
            lines.add(error(e.getMessage() + " (column " + (e.position() + 1) + ")"));
            int at = Math.max(0, Math.min(e.position(), source.length()));
            lines.add(Component.literal(" " + source.substring(0, at)).withStyle(ChatFormatting.GRAY)
                    .append(Component.literal(at < source.length() ? source.substring(at) : "⟵").withStyle(ChatFormatting.RED, ChatFormatting.UNDERLINE)));
            return lines;
        }
        if (minecraft.level == null || minecraft.player == null) {
            return List.of(error("Join a world first."));
        }
        try {
            Object value = expression.evaluate(new GameEnvironment(minecraft, MusicDirector.get()));
            Object shown = value instanceof Double d ? format(d) : value instanceof String s ? "'" + s + "'" : value;
            return List.of(Component.literal(source + " = ").withStyle(ChatFormatting.GRAY)
                    .append(Component.literal(String.valueOf(shown)).withStyle(valueColor(shown))));
        } catch (RuntimeException e) {
            return List.of(error("Evaluation failed: " + e));
        }
    }

    /** {@code /blocksong unfocused_volume <0..1>}: sets and saves the music volume for a background window. */
    public static List<Component> setUnfocusedVolume(float volume) {
        boolean saved = ConfigManager.set(new BlockSongConfig(volume));
        List<Component> lines = new ArrayList<>(unfocusedVolume());
        if (!saved) {
            lines.add(error("The setting could not be saved, see the log."));
        }
        return lines;
    }

    /** {@code /blocksong unfocused_volume}: shows the setting. */
    public static List<Component> unfocusedVolume() {
        float volume = ConfigManager.get().unfocusedVolume();
        String meaning = volume <= 0f ? " (muted)" : volume >= 1f ? " (unchanged)" : "";
        return List.of(label("Volume while the game window is in the background: ")
                .append(Component.literal(format(volume) + meaning).withStyle(ChatFormatting.WHITE)));
    }

    /** {@code /blocksong help}: commands, variables and functions. */
    public static List<Component> help() {
        List<Component> lines = new ArrayList<>();
        lines.add(header("help"));
        lines.add(Component.literal("/blocksong status | tracks | vars | eval <expression> | unfocused_volume [0-1]").withStyle(ChatFormatting.WHITE));
        lines.add(label("Tracks: ").append(Component.literal("assets/<namespace>/blocksong/tracks/<name>.json in a resource pack").withStyle(ChatFormatting.GRAY)));
        lines.add(label("Operators: ").append(Component.literal("&& || ! (and or not)  == != < <= > >=  + - * / %  a ? b : c").withStyle(ChatFormatting.GRAY)));
        lines.add(label("Functions:"));
        for (String f : Expression.functionSignatures()) {
            lines.add(Component.literal("  " + f).withStyle(ChatFormatting.GRAY));
        }
        lines.add(label("Variables:"));
        for (Variable v : Variable.values()) {
            lines.add(Component.literal("  " + v.scriptName()).withStyle(ChatFormatting.WHITE)
                    .append(Component.literal(" (" + v.type() + ") " + v.description()).withStyle(ChatFormatting.GRAY)));
        }
        return lines;
    }

    private static Component layerLine(TrackDefinition.Layer layer, float level) {
        MutableComponent line = Component.literal(String.format(Locale.ROOT, " %3.0f %% ", level * 100)).withStyle(level > 0 ? ChatFormatting.GREEN : ChatFormatting.DARK_GRAY)
                .append(Component.literal(layer.sound()).withStyle(ChatFormatting.WHITE));
        if (layer.volume().expression() != null) {
            line.append(Component.literal("  " + layer.volume().expression().source()).withStyle(ChatFormatting.DARK_GRAY));
        }
        return line;
    }

    private static MutableComponent header(String title) {
        return Component.literal("[BlockSong] ").withStyle(ChatFormatting.GOLD).append(Component.literal(title).withStyle(ChatFormatting.YELLOW));
    }

    private static MutableComponent label(String text) {
        return Component.literal(text).withStyle(ChatFormatting.AQUA);
    }

    private static MutableComponent error(String text) {
        return Component.literal("[BlockSong] ").withStyle(ChatFormatting.GOLD).append(Component.literal(text).withStyle(ChatFormatting.RED));
    }

    private static String format(double d) {
        return d == Math.rint(d) && Math.abs(d) < 1e15 ? String.valueOf((long) d) : String.format(Locale.ROOT, "%.2f", d);
    }

    private static ChatFormatting valueColor(Object value) {
        if (value instanceof Boolean b) {
            return b ? ChatFormatting.GREEN : ChatFormatting.RED;
        }
        return ChatFormatting.WHITE;
    }
}
