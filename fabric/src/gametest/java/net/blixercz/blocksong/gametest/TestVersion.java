package net.blixercz.blocksong.gametest;

import com.mojang.blaze3d.platform.Window;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.lang.reflect.Field;
import java.util.function.Consumer;

/** What the in-game test has to do differently for each Minecraft version and loader. */
final class TestVersion {
    private TestVersion() {
    }

    static boolean isVanillaMusicPlaying(Minecraft minecraft) {
        return minecraft.getMusicManager().getCurrentMusicTranslationKey() != null;
    }

    /** Sets the window's focus flag directly: the gametest API ignores the real focus events. */
    static void setWindowFocused(Minecraft minecraft, boolean focused) {
        try {
            Field field = Window.class.getDeclaredField("focused");
            field.setAccessible(true);
            field.setBoolean(minecraft.getWindow(), focused);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    static void disconnect(Minecraft minecraft) {
        minecraft.disconnectFromWorld(Component.literal("Test"));
    }

    static void onClientTick(Consumer<Minecraft> action) {
        ClientTickEvents.END_CLIENT_TICK.register(action::accept);
    }
}
