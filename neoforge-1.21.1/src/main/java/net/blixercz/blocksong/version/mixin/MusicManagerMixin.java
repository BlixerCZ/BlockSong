package net.blixercz.blocksong.version.mixin;

import net.blixercz.blocksong.music.MusicDirector;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.MusicManager;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Keeps vanilla music silent while BlockSong is playing or a jukebox can be heard. */
@Mixin(MusicManager.class)
public abstract class MusicManagerMixin {
    /** Vanilla music returns this long after a jukebox. */
    private static final int BLOCKSONG$DELAY_AFTER_JUKEBOX = 30 * 20;

    @Shadow
    @Final
    private Minecraft minecraft;
    @Shadow
    private @Nullable SoundInstance currentMusic;
    @Shadow
    private int nextSongDelay;

    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void blocksong$skipVanillaMusic(CallbackInfo ci) {
        MusicDirector director = MusicDirector.get();
        if (director.isActive()) {
            ci.cancel();
        } else if (director.isJukeboxPlaying()) {
            // This version can't fade a playing song out, so it has to stop.
            if (this.currentMusic != null) {
                this.minecraft.getSoundManager().stop(this.currentMusic);
                this.currentMusic = null;
            }
            this.nextSongDelay = BLOCKSONG$DELAY_AFTER_JUKEBOX;
            ci.cancel();
        }
    }
}
