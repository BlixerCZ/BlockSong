package net.blixercz.blocksong.mixin;

import net.blixercz.blocksong.music.MusicDirector;
import net.minecraft.client.sounds.SoundEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * BlockSong's audio output lives in the sound engine's OpenAL context, so it starts after the engine
 * has loaded and stops before the engine destroys the context (reload, F3+T, device change, quit).
 */
@Mixin(SoundEngine.class)
public abstract class SoundEngineMixin {
    @Shadow
    private boolean loaded;

    @Inject(method = "loadLibrary", at = @At("TAIL"))
    private void blocksong$startMusicOutput(CallbackInfo ci) {
        if (this.loaded) {
            MusicDirector.get().engine().startOutput();
        }
    }

    @Inject(method = {"destroy", "emergencyShutdown"}, at = @At("HEAD"))
    private void blocksong$stopMusicOutput(CallbackInfo ci) {
        if (this.loaded) {
            MusicDirector.get().engine().stopOutput();
        }
    }
}
