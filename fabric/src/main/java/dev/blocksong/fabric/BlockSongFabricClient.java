package dev.blocksong.fabric;

import dev.blocksong.BlockSongClient;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;

public final class BlockSongFabricClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        BlockSongClient.init();
        ClientTickEvents.END_CLIENT_TICK.register(BlockSongClient::tick);
    }
}
