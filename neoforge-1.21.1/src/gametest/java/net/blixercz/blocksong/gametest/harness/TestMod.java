package net.blixercz.blocksong.gametest.harness;

import net.blixercz.blocksong.gametest.BlockSongClientGameTest;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;

import java.nio.file.Files;
import java.util.concurrent.TimeUnit;

/** Starts the in-game test on the title screen and closes the game afterwards; any failure ends it with an error code. */
@Mod(value = "blocksong_gametest", dist = Dist.CLIENT)
public final class TestMod {
    private static final int TIMEOUT_MINUTES = 5;

    private final ClientGameTestContext context = new ClientGameTestContext();
    private boolean started;
    private volatile boolean passed;

    public TestMod() {
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, false, ClientTickEvent.Post.class, event -> onTick(Minecraft.getInstance()));
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            if (!passed) {
                System.out.println("[BlockSong test] FAILED: the game closed before the test was done");
                Runtime.getRuntime().halt(1);
            }
        }));
        Thread watchdog = new Thread(() -> {
            try {
                TimeUnit.MINUTES.sleep(TIMEOUT_MINUTES);
            } catch (InterruptedException e) {
                return;
            }
            Thread.getAllStackTraces().forEach((thread, stack) -> {
                System.out.println(thread);
                for (StackTraceElement element : stack) {
                    System.out.println("    at " + element);
                }
            });
            fail(new AssertionError("Not done after " + TIMEOUT_MINUTES + " minutes"));
        }, "BlockSong Test Watchdog");
        watchdog.setDaemon(true);
        watchdog.start();
    }

    private void onTick(Minecraft minecraft) {
        if (passed) {
            return;
        }
        if (started) {
            context.onTickEnd(false);
        } else if (minecraft.getOverlay() == null && minecraft.screen instanceof TitleScreen) {
            started = true;
            Thread test = new Thread(this::runTest, "Test thread");
            test.setDaemon(true);
            test.start();
            context.onTickEnd(true);
        }
    }

    private void runTest() {
        try {
            // The profile has no BlockSong config, like the first start with the mod.
            check(Files.readString(Minecraft.getInstance().gameDirectory.toPath().resolve("options.txt")).contains("mod/blocksong:resourcepacks/examples"),
                    "the examples pack must stay selected for the next start");
            new BlockSongClientGameTest().runTest(context);
        } catch (Throwable e) {
            fail(e);
        }
        System.out.println("[BlockSong test] PASSED");
        context.runOnClient(m -> {
            passed = true;
            m.stop();
        });
        context.finish();
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static void fail(Throwable e) {
        System.out.println("[BlockSong test] FAILED: " + e);
        e.printStackTrace(System.out);
        System.out.flush();
        ProcessHandle.current().children().forEach(ProcessHandle::destroyForcibly); // servers the test has started
        Runtime.getRuntime().halt(1);
    }
}
