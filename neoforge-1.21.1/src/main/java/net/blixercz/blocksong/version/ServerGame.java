package net.blixercz.blocksong.version;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.structure.Structure;

/** Like {@link Game}, but for code that also runs on dedicated servers, where client classes don't exist. */
public final class ServerGame {
    private ServerGame() {
    }

    public static Registry<Structure> structures(ServerLevel level) {
        return level.registryAccess().registryOrThrow(Registries.STRUCTURE);
    }
}
