package net.blixercz.blocksong.fabric;

import net.fabricmc.api.ClientModInitializer;
import net.blixercz.blocksong.BlockSong;
import net.blixercz.blocksong.BlockSongClient;
import net.blixercz.blocksong.debug.BlockSongCommand;
import net.blixercz.blocksong.script.TrackLibrary;
import net.blixercz.blocksong.structures.StructuresPayload;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.resource.v1.ResourceLoader;
import net.fabricmc.fabric.api.resource.v1.pack.PackActivationType;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackType;

public final class BlockSongFabricClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        BlockSongClient.init();
        ClientTickEvents.END_CLIENT_TICK.register(BlockSongClient::tick);
        ClientPlayNetworking.registerGlobalReceiver(StructuresPayload.TYPE, (payload, context) -> BlockSongClient.onStructures(payload));
        ResourceLoader.get(PackType.CLIENT_RESOURCES).registerReloadListener(TrackLibrary.RELOAD_LISTENER_ID, TrackLibrary.get());
        ResourceLoader.registerBuiltinPack(
                Identifier.fromNamespaceAndPath(BlockSong.MOD_ID, BlockSongClient.EXAMPLES_PACK),
                FabricLoader.getInstance().getModContainer(BlockSong.MOD_ID).orElseThrow(),
                Component.literal("BlockSong Examples"),
                PackActivationType.DEFAULT_ENABLED);
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, context) ->
                BlockSongCommand.register(dispatcher, FabricClientCommandSource::sendFeedback));
    }
}
