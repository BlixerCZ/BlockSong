package net.blixercz.blocksong.neoforge;

import net.blixercz.blocksong.BlockSong;
import net.blixercz.blocksong.BlockSongClient;
import net.blixercz.blocksong.config.ConfigManager;
import net.blixercz.blocksong.debug.BlockSongCommand;
import net.blixercz.blocksong.script.TrackLibrary;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackSource;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.AddPackFindersEvent;

import java.util.List;

@Mod(value = BlockSong.MOD_ID, dist = Dist.CLIENT)
public final class BlockSongNeoForgeClient {
    private static final ResourceLocation EXAMPLES_PACK =
            ResourceLocation.fromNamespaceAndPath(BlockSong.MOD_ID, "resourcepacks/" + BlockSongClient.EXAMPLES_PACK);

    /** Keeps the selected examples for the next start. Not before the first tick: other mods add key bindings until then. */
    private boolean saveOptions;

    public BlockSongNeoForgeClient(IEventBus modBus) {
        boolean firstStart = !ConfigManager.exists();
        BlockSongClient.init();
        if (firstStart) {
            enableExamples();
            saveOptions = true;
        }
        modBus.addListener(RegisterClientReloadListenersEvent.class, event -> event.registerReloadListener(TrackLibrary.get()));
        modBus.addListener(AddPackFindersEvent.class, event -> event.addPackFinders(EXAMPLES_PACK, PackType.CLIENT_RESOURCES,
                Component.literal("BlockSong Examples"), PackSource.BUILT_IN, false, Pack.Position.TOP));
        NeoForge.EVENT_BUS.addListener(ClientTickEvent.Post.class, event -> {
            Minecraft minecraft = Minecraft.getInstance();
            if (saveOptions) {
                saveOptions = false;
                minecraft.options.save();
            }
            BlockSongClient.tick(minecraft);
        });
        NeoForge.EVENT_BUS.addListener(RegisterClientCommandsEvent.class, event ->
                BlockSongCommand.register(event.getDispatcher(), (source, line) -> source.sendSuccess(() -> line, false)));
    }

    /**
     * NeoForge has no packs that are on by default and can be turned off, so this selects the examples the
     * first time the game starts with BlockSong. The game reads the selection after mods are constructed.
     */
    private static void enableExamples() {
        List<String> selected = Minecraft.getInstance().options.resourcePacks;
        String id = "mod/" + EXAMPLES_PACK; // the id AddPackFindersEvent gives it
        if (!selected.contains(id)) {
            selected.add(id);
        }
    }
}
