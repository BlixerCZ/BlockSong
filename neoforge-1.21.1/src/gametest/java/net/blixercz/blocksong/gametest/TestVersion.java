package net.blixercz.blocksong.gametest;

import net.minecraft.client.Minecraft;
import net.minecraft.client.sounds.MusicManager;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;

import java.lang.reflect.Field;
import java.util.function.Consumer;

/** What the in-game test has to do differently for each Minecraft version and loader. */
final class TestVersion {
    private TestVersion() {
    }

    static boolean isVanillaMusicPlaying(Minecraft minecraft) {
        try {
            Field field = MusicManager.class.getDeclaredField("currentMusic");
            field.setAccessible(true);
            return field.get(minecraft.getMusicManager()) != null;
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    static void setWindowFocused(Minecraft minecraft, boolean focused) {
        minecraft.setWindowActive(focused);
    }

    static void disconnect(Minecraft minecraft) {
        minecraft.level.disconnect();
        minecraft.disconnect();
    }

    static void onClientTick(Consumer<Minecraft> action) {
        NeoForge.EVENT_BUS.addListener(ClientTickEvent.Post.class, event -> action.accept(Minecraft.getInstance()));
    }
}
