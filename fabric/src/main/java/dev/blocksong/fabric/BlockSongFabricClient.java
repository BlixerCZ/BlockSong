package dev.blocksong.fabric;

import com.mojang.brigadier.CommandDispatcher;
import net.fabricmc.api.ClientModInitializer;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import dev.blocksong.BlockSong;
import dev.blocksong.BlockSongClient;
import dev.blocksong.debug.BlockSongDebug;
import dev.blocksong.script.TrackLibrary;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.resource.v1.ResourceLoader;
import net.fabricmc.fabric.api.resource.v1.pack.PackActivationType;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackType;

import java.util.List;
import java.util.function.Function;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal;

public final class BlockSongFabricClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        BlockSongClient.init();
        ClientTickEvents.END_CLIENT_TICK.register(BlockSongClient::tick);
        ResourceLoader.get(PackType.CLIENT_RESOURCES).registerReloadListener(TrackLibrary.RELOAD_LISTENER_ID, TrackLibrary.get());
        ResourceLoader.registerBuiltinPack(
                Identifier.fromNamespaceAndPath(BlockSong.MOD_ID, BlockSongClient.EXAMPLES_PACK),
                FabricLoader.getInstance().getModContainer(BlockSong.MOD_ID).orElseThrow(),
                Component.literal("BlockSong Examples"),
                PackActivationType.DEFAULT_ENABLED);
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, context) -> registerCommands(dispatcher));
    }

    private static void registerCommands(CommandDispatcher<FabricClientCommandSource> dispatcher) {
        dispatcher.register(literal("blocksong")
                .executes(c -> print(c, s -> BlockSongDebug.help()))
                .then(literal("help").executes(c -> print(c, s -> BlockSongDebug.help())))
                .then(literal("status").executes(c -> print(c, s -> BlockSongDebug.status(s.getClient()))))
                .then(literal("tracks").executes(c -> print(c, s -> BlockSongDebug.tracks(s.getClient()))))
                .then(literal("vars").executes(c -> print(c, s -> BlockSongDebug.vars(s.getClient()))))
                .then(literal("unfocused_volume")
                        .executes(c -> print(c, s -> BlockSongDebug.unfocusedVolume()))
                        .then(argument("volume", FloatArgumentType.floatArg(0f, 1f))
                                .executes(c -> print(c, s -> BlockSongDebug.setUnfocusedVolume(FloatArgumentType.getFloat(c, "volume"))))))
                .then(literal("eval").then(argument("expression", StringArgumentType.greedyString())
                        .executes(c -> print(c, s -> BlockSongDebug.eval(s.getClient(), StringArgumentType.getString(c, "expression")))))));
    }

    private static int print(CommandContext<FabricClientCommandSource> context, Function<FabricClientCommandSource, List<Component>> output) {
        FabricClientCommandSource source = context.getSource();
        output.apply(source).forEach(source::sendFeedback);
        return 1;
    }
}
