package net.blixercz.blocksong.gametest.harness;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.network.chat.Component;
import net.minecraft.client.gui.screens.GenericMessageScreen;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.ChunkPos;

import java.util.function.Consumer;

/** An open singleplayer world; closing it returns to the title screen. */
public final class TestSingleplayerContext implements AutoCloseable {
    private final ClientGameTestContext context;
    private final TestWorldSave save;

    TestSingleplayerContext(ClientGameTestContext context, TestWorldSave save) {
        this.context = context;
        this.save = save;
        context.waitFor("the world", () -> {
            Minecraft m = Minecraft.getInstance();
            return m.level != null && m.player != null && m.screen == null && m.getOverlay() == null;
        });
    }

    public TestWorldSave getWorldSave() {
        return save;
    }

    public Server getServer() {
        return new Server();
    }

    public Connection getConnection() {
        return new Connection();
    }

    @Override
    public void close() {
        context.runOnClient(m -> {
            m.level.disconnect();
            m.disconnect(new GenericMessageScreen(Component.literal("Saving")));
            m.setScreen(new TitleScreen());
        });
    }

    public final class Server {
        /** Runs a command from the server console and waits until it is done. */
        public void runCommand(String command) {
            IntegratedServer server = context.computeOnClient(Minecraft::getSingleplayerServer);
            server.submit(() -> server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), command)).join();
        }

        public void runOnServer(Consumer<MinecraftServer> action) {
            IntegratedServer server = context.computeOnClient(Minecraft::getSingleplayerServer);
            server.submit(() -> action.accept(server)).join();
        }
    }

    public final class Connection {
        public void waitForChunksDownload() {
            context.waitTicks(10); // a teleport has to arrive first
            context.waitFor("chunks", () -> {
                Minecraft m = Minecraft.getInstance();
                ChunkPos center = m.player.chunkPosition();
                return ChunkPos.rangeClosed(center, 4).allMatch(pos -> m.level.getChunkSource().hasChunk(pos.x, pos.z));
            });
        }

        public void waitForChunksRender() {
            waitForChunksDownload();
            context.waitFor("rendered chunks", () -> Minecraft.getInstance().levelRenderer.hasRenderedAllSections());
        }
    }
}
