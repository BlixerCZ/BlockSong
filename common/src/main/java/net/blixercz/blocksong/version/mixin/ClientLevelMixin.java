package net.blixercz.blocksong.version.mixin;

import net.blixercz.blocksong.music.MusicDirector;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Tells the block scanner about chunks coming and going. */
@Mixin(ClientLevel.class)
public abstract class ClientLevelMixin {
    @Inject(method = "onChunkLoaded", at = @At("TAIL"))
    private void blocksong$onChunkLoaded(ChunkPos pos, CallbackInfo ci) {
        MusicDirector.get().blocks().onChunkChanged((ClientLevel) (Object) this, pos.x(), pos.z());
    }

    @Inject(method = "unload", at = @At("TAIL"))
    private void blocksong$onChunkUnloaded(LevelChunk chunk, CallbackInfo ci) {
        MusicDirector.get().blocks().onChunkChanged((ClientLevel) (Object) this, chunk.getPos().x(), chunk.getPos().z());
    }
}
