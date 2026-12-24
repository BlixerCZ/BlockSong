package net.blixercz.blocksong.structures;

import io.netty.buffer.ByteBuf;
import net.blixercz.blocksong.BlockSong;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.List;

/**
 * Tells a player's BlockSong which structures the player is inside. Clients don't know the server's structures,
 * so it has names and tags instead of registry entries.
 *
 * @param ids  structures with a piece at the player's position, e.g. {@code minecraft:ancient_city}
 * @param tags tags of those structures, without {@code #}
 */
public record StructuresPayload(List<String> ids, List<String> tags) implements CustomPacketPayload {
    public static final Type<StructuresPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath(BlockSong.MOD_ID, "structures"));

    private static final StreamCodec<ByteBuf, List<String>> STRINGS = ByteBufCodecs.STRING_UTF8.apply(ByteBufCodecs.list());
    public static final StreamCodec<RegistryFriendlyByteBuf, StructuresPayload> CODEC =
            StreamCodec.composite(STRINGS, StructuresPayload::ids, STRINGS, StructuresPayload::tags, StructuresPayload::new);

    @Override
    public Type<StructuresPayload> type() {
        return TYPE;
    }
}
