package net.blixercz.blocksong.version.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.blixercz.blocksong.music.MusicDirector;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.MusicManager;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Keeps vanilla music silent while BlockSong is playing or a jukebox can be heard. */
@Mixin(MusicManager.class)
public abstract class MusicManagerMixin {
    @Shadow
    private @Nullable SoundInstance currentMusic;

    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void blocksong$skipVanillaMusic(CallbackInfo ci) {
        MusicDirector director = MusicDirector.get();
        // Vanilla music that is already playing next to a jukebox keeps ticking, so it can fade out below.
        if (director.isActive() || (director.isJukeboxPlaying() && this.currentMusic == null)) {
            ci.cancel();
        }
    }

    /** Uses vanilla's own fade (as in biomes with a lower music volume) to give way to a jukebox. */
    @ModifyExpressionValue(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;getMusicVolume()F"))
    private float blocksong$fadeForJukebox(float volume) {
        return MusicDirector.get().isJukeboxPlaying() ? 0f : volume;
    }
}
