package me.dinaster85.flashbackcontainers.test;

import com.moulberry.flashback.Flashback;
import com.moulberry.flashback.playback.ReplayPlayer;
import com.moulberry.flashback.playback.ReplayServer;
import me.dinaster85.flashbackcontainers.PhantomContainerRenderer;
import me.dinaster85.flashbackcontainers.PlaybackState;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.trading.Merchant;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.function.Predicate;
import java.util.stream.Stream;

// Records a session with every kind of screen the mod handles, then opens the replay,
// spectates the recording player and takes a screenshot of each screen as it is shown.
public class ReplayTest implements FabricClientGameTest {

    private static final String[] SCREENS = {
        "minecraft:generic_9x3", "minecraft:furnace", "minecraft:stonecutter", "minecraft:lectern",
        "minecraft:merchant", "flashback_containers:player_inventory", "flashback_containers:creative_inventory"
    };

    private BlockPos origin;

    @Override
    public void runTest(ClientGameTestContext context) {
        context.runOnClient(minecraft -> {
            Flashback.getConfig().recordingControls.quicksave = true;
            Flashback.getConfig().recordingControls.showRecordingToasts = false;
        });
        record(context);
        replay(context, newestReplay());
    }

    private void record(ClientGameTestContext context) {
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            TestServerContext server = world.getServer();
            context.waitTicks(60);
            origin = context.computeOnClient(minecraft -> minecraft.player.blockPosition());

            server.runCommand("gamemode survival @a");
            server.runCommand("give @a minecraft:stone 32");
            server.runCommand("give @a minecraft:iron_pickaxe 1");
            server.runCommand("xp set @a 12 levels");
            server.runCommand(at("setblock", 2, 0, 0) + " minecraft:chest{Items:[{Slot:0b,id:\"minecraft:diamond\",count:12},{Slot:4b,id:\"minecraft:golden_apple\",count:3}]}");
            server.runCommand(at("setblock", 2, 0, 2) + " minecraft:furnace{Items:[{Slot:0b,id:\"minecraft:raw_iron\",count:8},{Slot:1b,id:\"minecraft:coal\",count:8}]}");
            server.runCommand(at("setblock", -2, 0, 0) + " minecraft:stonecutter");
            server.runCommand(at("setblock", -2, 0, 2) + " minecraft:lectern[has_book=true]{Book:{id:\"minecraft:written_book\",count:1,components:{\"minecraft:written_book_content\":{title:\"Test\",author:\"tester\",pages:[\"This is the first page of the lectern book.\",\"Second page.\"]}}}}");
            server.runCommand(at("summon minecraft:villager", 0, 0, 2) + " {NoAI:1b,VillagerData:{profession:\"minecraft:farmer\",level:2,type:\"minecraft:plains\"}}");
            context.waitTicks(20);

            context.runOnClient(minecraft -> Flashback.startRecordingReplay());
            context.waitTicks(60);

            openBlock(context, server, 2, 0, 0);
            server.runOnServer(s -> {
                ServerPlayer player = s.getPlayerList().getPlayers().getFirst();
                ItemStack diamonds = player.containerMenu.getSlot(0).getItem().copy();
                player.containerMenu.getSlot(0).set(ItemStack.EMPTY);
                player.containerMenu.getSlot(20).set(diamonds);
                player.containerMenu.broadcastChanges();
            });
            showFor(context, "chest");

            openBlock(context, server, 2, 0, 2);
            showFor(context, "furnace");

            openBlock(context, server, -2, 0, 0);
            server.runOnServer(s -> {
                ServerPlayer player = s.getPlayerList().getPlayers().getFirst();
                player.containerMenu.getSlot(0).set(new ItemStack(Items.STONE, 16));
                player.containerMenu.broadcastChanges();
            });
            showFor(context, "stonecutter");

            openBlock(context, server, -2, 0, 2);
            showFor(context, "lectern");

            server.runOnServer(s -> {
                ServerPlayer player = s.getPlayerList().getPlayers().getFirst();
                for (Entity entity : player.level().getAllEntities()) {
                    if (entity instanceof Merchant merchant) {
                        merchant.setTradingPlayer(player);
                        merchant.openTradingScreen(player, Component.literal("Farmer"), 2);
                        break;
                    }
                }
            });
            context.waitTicks(10);
            showFor(context, "villager");

            context.runOnClient(minecraft -> minecraft.gui.setScreen(new InventoryScreen(minecraft.player)));
            showFor(context, "inventory");

            server.runCommand("gamemode creative @a");
            context.waitTicks(10);
            context.runOnClient(minecraft -> minecraft.gui.setScreen(
                new CreativeModeInventoryScreen(minecraft.player, minecraft.level.enabledFeatures(), false)));
            showFor(context, "creative");

            context.runOnClient(minecraft -> Flashback.finishRecordingReplay());
            context.waitTicks(40);
        }
    }

    private void replay(ClientGameTestContext context, Path replay) {
        // Queued, not called: inside a test task the framework postpones world loading,
        // and Flashback's "make this a replay server" flag is gone by then
        context.runOnClient(minecraft -> minecraft.schedule(() -> Flashback.openReplayWorld(replay)));
        await(context, "replay_world", minecraft -> Flashback.isInReplay() && minecraft.level != null && minecraft.player != null
            && minecraft.getSingleplayerServer() instanceof ReplayServer);
        context.waitTicks(100);

        context.runOnClient(minecraft -> {
            ReplayServer server = (ReplayServer) minecraft.getSingleplayerServer();
            server.execute(() -> {
                for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                    if (player instanceof ReplayPlayer viewer) {
                        viewer.setCamera(viewer.level().getEntity(server.getLocalPlayerId()));
                    }
                }
            });
        });
        await(context, "spectating", minecraft -> minecraft.getCameraEntity() != minecraft.player);
        context.runOnClient(minecraft -> ((ReplayServer) minecraft.getSingleplayerServer()).replayPaused = false);

        for (String id : SCREENS) {
            String name = id.substring(id.indexOf(':') + 1);
            await(context, name, minecraft -> id.equals(String.valueOf(PhantomContainerRenderer.shownMenuType())));
            context.waitTicks(20);
            context.takeScreenshot("replay_" + name);
            System.out.println("[replay test] shown: " + id);
        }

        context.runOnClient(minecraft -> {
            if (!PhantomContainerRenderer.brokenMenuTypes().isEmpty()) {
                throw new AssertionError("Screens that failed to draw: " + PhantomContainerRenderer.brokenMenuTypes());
            }
        });
        context.runOnClient(minecraft -> {
            minecraft.level.disconnect(Component.empty());
            minecraft.disconnectWithProgressScreen();
            minecraft.gui.setScreen(new TitleScreen());
        });
        System.out.println("[replay test] PASSED");
    }

    // waitFor() that says what the game was doing when it gave up
    private void await(ClientGameTestContext context, String what, Predicate<Minecraft> condition) {
        for (int i = 0; i < 1200; i++) {
            if (context.computeOnClient(condition::test)) return;
            if (i % 200 == 100) System.out.println("[replay test] waiting for " + what + ": " + context.computeOnClient(ReplayTest::describe));
            context.waitTick();
        }
        String state = context.computeOnClient(ReplayTest::describe);
        context.takeScreenshot("timeout_" + what);
        throw new AssertionError("Timed out waiting for " + what + ": " + state);
    }

    private static String describe(Minecraft minecraft) {
        PlaybackState.Snapshot snapshot = PlaybackState.get();
        String state = "inReplay=" + Flashback.isInReplay()
            + " screen=" + (minecraft.gui.screen() == null ? null : minecraft.gui.screen().getClass().getSimpleName())
            + " level=" + (minecraft.level != null) + " player=" + (minecraft.player != null)
            + " camera=" + (minecraft.getCameraEntity() == null ? null : minecraft.getCameraEntity().getId())
            + " server=" + (minecraft.getSingleplayerServer() == null ? null : minecraft.getSingleplayerServer().getClass().getSimpleName())
            + " recorded=" + (snapshot == null ? null : snapshot.state() == null ? "closed" : snapshot.state().menuType())
            + " shown=" + PhantomContainerRenderer.shownMenuType();
        if (minecraft.getSingleplayerServer() instanceof ReplayServer server) {
            state += " tick=" + server.getReplayTick() + "/" + server.getTotalReplayTicks() + " paused=" + server.replayPaused;
        }
        return state;
    }

    private String at(String command, int x, int y, int z) {
        return command + " " + (origin.getX() + x) + " " + (origin.getY() + y) + " " + (origin.getZ() + z);
    }

    private void openBlock(ClientGameTestContext context, TestServerContext server, int x, int y, int z) {
        BlockPos pos = origin.offset(x, y, z);
        server.runOnServer(s -> {
            ServerPlayer player = s.getPlayerList().getPlayers().getFirst();
            MenuProvider provider = player.level().getBlockState(pos).getMenuProvider(player.level(), pos);
            if (provider == null) provider = (MenuProvider) player.level().getBlockEntity(pos);
            player.openMenu(provider);
        });
        context.waitTicks(10);
    }

    // move the mouse over the screen for a while, take a picture of the real thing, close it
    private void showFor(ClientGameTestContext context, String name) {
        context.waitTicks(5);
        int width = context.computeOnClient(minecraft -> minecraft.getWindow().getScreenWidth());
        int height = context.computeOnClient(minecraft -> minecraft.getWindow().getScreenHeight());
        for (int i = 0; i < 40; i++) {
            context.getInput().setCursorPos(width * 0.40 + i * width * 0.003, height * 0.55);
            context.waitTick();
        }
        context.takeScreenshot("live_" + name);
        context.runOnClient(minecraft -> {
            minecraft.player.closeContainer();
            minecraft.gui.setScreen(null);
        });
        context.waitTicks(15);
    }

    private static Path newestReplay() {
        try (Stream<Path> files = Files.list(Flashback.getReplayFolder())) {
            return files.filter(path -> path.toString().endsWith(".zip"))
                .max(Comparator.comparingLong(path -> path.toFile().lastModified()))
                .orElseThrow(() -> new AssertionError("No replay was saved"));
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }
}
