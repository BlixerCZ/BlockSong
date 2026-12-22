package net.blixercz.blocksong.gametest.harness;

import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.Screen;

import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/** Runs the test thread and the client in turns: the client stands still between ticks until the test waits for the next one. */
public final class ClientGameTestContext {
    private static final FutureTask<?> NEXT_TICK = new FutureTask<>(() -> null);

    private final BlockingQueue<FutureTask<?>> tasks = new LinkedBlockingQueue<>();
    private final Semaphore ticks = new Semaphore(0);
    private boolean busy; // client thread only

    /** Called by the client after every tick. */
    void onTickEnd(boolean first) {
        if (busy) {
            return; // the task being run ticks the client itself, for example while loading a world
        }
        busy = true;
        try {
            if (!first) {
                ticks.release();
            }
            for (FutureTask<?> task = tasks.take(); task != NEXT_TICK; task = tasks.take()) {
                task.run();
            }
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        } finally {
            busy = false;
        }
    }

    /** Lets the client run on without the test. */
    void finish() {
        tasks.add(NEXT_TICK);
    }

    public void waitTick() {
        tasks.add(NEXT_TICK);
        ticks.acquireUninterruptibly();
    }

    public void waitTicks(int count) {
        for (int i = 0; i < count; i++) {
            waitTick();
        }
    }

    void waitFor(String what, BooleanSupplier condition) {
        for (int i = 0; i < 1200; i++) {
            if (computeOnClient(m -> condition.getAsBoolean())) {
                return;
            }
            waitTick();
        }
        throw new AssertionError("Timed out waiting for " + what);
    }

    public <T> T computeOnClient(Function<Minecraft, T> function) {
        FutureTask<T> task = new FutureTask<>(() -> function.apply(Minecraft.getInstance()));
        tasks.add(task);
        try {
            return task.get();
        } catch (ExecutionException e) {
            throw new AssertionError(e.getCause().getMessage(), e.getCause());
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    public void runOnClient(Consumer<Minecraft> action) {
        computeOnClient(m -> {
            action.accept(m);
            return null;
        });
    }

    public void setScreen(Supplier<Screen> screen) {
        runOnClient(m -> m.setScreen(screen.get()));
    }

    public void takeScreenshot(String name) {
        runOnClient(m -> Screenshot.grab(m.gameDirectory, name + ".png", m.getMainRenderTarget(), message -> { }));
        waitTicks(5);
    }

    public TestWorldBuilder worldBuilder() {
        return new TestWorldBuilder(this);
    }
}
