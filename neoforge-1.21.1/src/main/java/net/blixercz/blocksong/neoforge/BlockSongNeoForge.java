package net.blixercz.blocksong.neoforge;

import net.blixercz.blocksong.BlockSong;
import net.blixercz.blocksong.BlockSongClient;
import net.blixercz.blocksong.structures.StructureSender;
import net.blixercz.blocksong.structures.StructuresPayload;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** The part that runs on dedicated servers too; everything else is in {@link BlockSongNeoForgeClient}. */
@Mod(BlockSong.MOD_ID)
public final class BlockSongNeoForge {
    private static final String NETWORK_VERSION = "1";

    public BlockSongNeoForge(IEventBus modBus) {
        // Optional: players and servers without BlockSong can connect to those that have it.
        modBus.addListener(RegisterPayloadHandlersEvent.class, event -> event.registrar(NETWORK_VERSION).optional()
                .playToClient(StructuresPayload.TYPE, StructuresPayload.CODEC, (payload, context) -> BlockSongClient.onStructures(payload)));
        NeoForge.EVENT_BUS.addListener(ServerTickEvent.Post.class, event -> StructureSender.tick(event.getServer()));
    }
}
