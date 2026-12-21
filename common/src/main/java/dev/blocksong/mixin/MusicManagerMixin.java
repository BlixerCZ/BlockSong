package dev.blocksong.mixin;

import dev.blocksong.music.MusicDirector;
import net.minecraft.client.sounds.MusicManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Keeps vanilla music silent while BlockSong is playing. */
@Mixin(MusicManager.class)
public abstract class MusicManagerMixin {
    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void blocksong$skipVanillaMusic(CallbackInfo ci) {
        if (MusicDirector.get().isActive()) {
            ci.cancel();
        }
    }
}
