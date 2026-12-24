package net.blixercz.blocksong.fabric;

import net.blixercz.blocksong.structures.StructureSender;
import net.blixercz.blocksong.structures.StructuresPayload;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;

/** The part that runs on dedicated servers too; everything else is in {@link BlockSongFabricClient}. */
public final class BlockSongFabric implements ModInitializer {
    @Override
    public void onInitialize() {
        PayloadTypeRegistry.clientboundPlay().register(StructuresPayload.TYPE, StructuresPayload.CODEC);
        ServerTickEvents.END_SERVER_TICK.register(StructureSender::tick);
    }
}
