package net.blixercz.blocksong.debug;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Function;

/**
 * The {@code /blocksong} client command. Every loader registers it with its own kind of command source.
 *
 * @param <S> the loader's client command source
 */
public final class BlockSongCommand<S> {
    private final BiConsumer<S, Component> print;

    private BlockSongCommand(BiConsumer<S, Component> print) {
        this.print = print;
    }

    /** @param print shows a line of output to the player */
    public static <S> void register(CommandDispatcher<S> dispatcher, BiConsumer<S, Component> print) {
        dispatcher.register(new BlockSongCommand<>(print).build());
    }

    private LiteralArgumentBuilder<S> build() {
        return literal("blocksong")
                .executes(c -> show(c, m -> BlockSongDebug.help()))
                .then(literal("help").executes(c -> show(c, m -> BlockSongDebug.help())))
                .then(literal("status").executes(c -> show(c, BlockSongDebug::status)))
                .then(literal("tracks").executes(c -> show(c, BlockSongDebug::tracks)))
                .then(literal("vars").executes(c -> show(c, BlockSongDebug::vars)))
                .then(literal("unfocused_volume")
                        .executes(c -> show(c, m -> BlockSongDebug.unfocusedVolume()))
                        .then(argument("volume", FloatArgumentType.floatArg(0f, 1f))
                                .executes(c -> show(c, m -> BlockSongDebug.setUnfocusedVolume(FloatArgumentType.getFloat(c, "volume"))))))
                .then(literal("eval").then(argument("expression", StringArgumentType.greedyString())
                        .executes(c -> show(c, m -> BlockSongDebug.eval(m, StringArgumentType.getString(c, "expression"))))));
    }

    private int show(CommandContext<S> context, Function<Minecraft, List<Component>> output) {
        output.apply(Minecraft.getInstance()).forEach(line -> print.accept(context.getSource(), line));
        return 1;
    }

    private LiteralArgumentBuilder<S> literal(String name) {
        return LiteralArgumentBuilder.literal(name);
    }

    private <T> RequiredArgumentBuilder<S, T> argument(String name, ArgumentType<T> type) {
        return RequiredArgumentBuilder.argument(name, type);
    }
}
