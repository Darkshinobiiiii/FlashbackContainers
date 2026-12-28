package me.dinaster85.flashbackcontainers;

import com.moulberry.flashback.Flashback;
import com.moulberry.flashback.action.Action;
import com.moulberry.flashback.record.Recorder;
import io.netty.buffer.Unpooled;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.gui.screens.inventory.LecternScreen;
import net.minecraft.client.gui.screens.inventory.StonecutterScreen;
import net.minecraft.world.inventory.StonecutterMenu;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.gui.screens.inventory.MerchantScreen;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.Consumer;

public class ContainerRecorder {

    // full state every second even without changes, so seeking finds it fast
    private static final int HEARTBEAT_TICKS = 20;

    private static Recorder lastRecorder;
    private static ContainerState lastWritten;
    private static boolean wroteAnything = false;
    private static int ticksSinceWrite = 0;

    private static final TreeMap<Float, ActionContainerMouse.Point> frameMouse = new TreeMap<>(); // partial tick -> mouse
    private static ActionContainerMouse.Point lastTickMouse; // position at the end of the previous tick

    // set on the first error, also from Flashback's writer thread
    private static volatile boolean disabled = false;

    public static void tick(Minecraft minecraft) {
        if (disabled) return;
        try {
            tickInner(minecraft);
        } catch (RuntimeException | LinkageError e) {
            disable(e);
        }
    }

    // called every frame, remembers where the mouse was at which moment of the tick
    public static void trackFrame(Minecraft minecraft, float partialTick) {
        if (disabled) return;
        try {
            trackFrameInner(minecraft, partialTick);
        } catch (RuntimeException | LinkageError e) {
            disable(e);
        }
    }

    private static synchronized void disable(Throwable e) {
        if (disabled) return;
        disabled = true;
        FlashbackContainers.LOGGER.error("Failed to record containers, disabling it for this session", e);
    }

    private static void tickInner(Minecraft minecraft) {
        Recorder recorder = Flashback.RECORDER;
        if (recorder == null || Flashback.isInReplay() || minecraft.player == null) {
            lastRecorder = null;
            return;
        }
        if (recorder != lastRecorder) {
            lastRecorder = recorder;
            lastWritten = null;
            wroteAnything = false;
            ticksSinceWrite = 0;
        }
        if (!recorder.readyToWrite()) return;

        Screen screen = findScreen(minecraft);
        ContainerState now = capture(minecraft, screen);
        ticksSinceWrite++;

        boolean itemsChanged;
        if (!wroteAnything) itemsChanged = true;
        else if (now == null) itemsChanged = lastWritten != null;
        else itemsChanged = !now.sameItems(lastWritten);

        boolean experienceChanged = now != null && lastWritten != null && !Objects.equals(now.experience(), lastWritten.experience());

        if (itemsChanged || experienceChanged || ticksSinceWrite >= HEARTBEAT_TICKS) {
            submit(minecraft, recorder, ActionContainerState.INSTANCE, buf -> ContainerState.encode(buf, now));
            lastWritten = now;
            wroteAnything = true;
            ticksSinceWrite = 0;
        } else if (now != null && !Arrays.equals(now.data(), lastWritten.data())) {
            submit(minecraft, recorder, ActionContainerData.INSTANCE, buf -> ActionContainerData.encode(buf, now.containerId(), now.data()));
            lastWritten = now;
        }

        // every tick, even if the mouse did not move: playback smooths between the points
        if (now != null && screen != null) {
            writeMouse(minecraft, recorder, mousePosition(minecraft, screen));
        } else {
            frameMouse.clear();
            lastTickMouse = null;
        }
    }

    private static void trackFrameInner(Minecraft minecraft, float partialTick) {
        Recorder recorder = Flashback.RECORDER;
        if (recorder == null || Flashback.isInReplay() || minecraft.player == null || !recorder.readyToWrite()) return;

        Screen screen = findScreen(minecraft);
        if (screen != null) frameMouse.put(partialTick, mousePosition(minecraft, screen));
    }

    // encoded here, so a failed encode never leaves a half-written action in the replay
    private static void submit(Minecraft minecraft, Recorder recorder, Action action, Consumer<RegistryFriendlyByteBuf> encoder) {
        if (disabled) return;
        byte[] bytes;
        try {
            ClientPacketListener connection = minecraft.getConnection();
            if (connection == null) return;
            RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), connection.registryAccess());
            try {
                encoder.accept(buf);
                bytes = new byte[buf.readableBytes()];
                buf.readBytes(bytes);
            } finally {
                buf.release();
            }
        } catch (RuntimeException | LinkageError e) {
            disable(e);
            return;
        }

        recorder.submitCustomTask(writer -> {
            try {
                writer.startAction(action);
                writer.friendlyByteBuf().writeBytes(bytes);
                writer.finishAction(action);
            } catch (RuntimeException | LinkageError e) {
                disable(e);
            }
        });
    }

    // Same as Flashback does for the player: "local player updates per second" / 20 steps per tick.
    // Every sample is placed at the moment it was taken. The position read while ticking belongs to the
    // current frame, which is already partialTick past the end of the tick: treating it as the end of
    // the tick made the cursor speed up and slow down, more so at low frame rates.
    private static void writeMouse(Minecraft minecraft, Recorder recorder, ActionContainerMouse.Point current) {
        float partialTick = Math.clamp(minecraft.getDeltaTracker().getGameTimeDeltaPartialTick(true), 0, 1);
        TreeMap<Float, ActionContainerMouse.Point> samples = new TreeMap<>(frameMouse);
        samples.put(1 + partialTick, current);
        samples.put(0f, lastTickMouse != null ? lastTickMouse : samples.firstEntry().getValue());

        int steps = Math.max(1, Flashback.getConfig().recording.localPlayerUpdatesPerSecond / 20);
        List<ActionContainerMouse.Point> points = new ArrayList<>(steps + 1);
        for (int i = 0; i <= steps; i++) {
            float time = (float) i / steps;
            Map.Entry<Float, ActionContainerMouse.Point> from = samples.floorEntry(time);
            Map.Entry<Float, ActionContainerMouse.Point> to = samples.ceilingEntry(time);
            float length = to.getKey() - from.getKey();
            float t = length > 0 ? (time - from.getKey()) / length : 0;
            points.add(new ActionContainerMouse.Point(
                from.getValue().x() + (to.getValue().x() - from.getValue().x()) * t,
                from.getValue().y() + (to.getValue().y() - from.getValue().y()) * t));
        }

        lastTickMouse = points.getLast();
        frameMouse.clear();

        submit(minecraft, recorder, ActionContainerMouse.INSTANCE, buf -> ActionContainerMouse.encode(buf, points));
    }

    private static ActionContainerMouse.Point mousePosition(Minecraft minecraft, Screen screen) {
        float x = (float) (minecraft.mouseHandler.getScaledXPos(minecraft.getWindow()) - ScreenOrigin.x(screen));
        float y = (float) (minecraft.mouseHandler.getScaledYPos(minecraft.getWindow()) - ScreenOrigin.y(screen));
        return new ActionContainerMouse.Point(x, y);
    }

    private static Screen findScreen(Minecraft minecraft) {
        AbstractContainerMenu menu = minecraft.player.containerMenu;
        if (menu == null) menu = minecraft.player.inventoryMenu;

        Screen open = minecraft.gui.screen();
        // the creative screen makes its own menu the player's open one
        if (open instanceof CreativeModeInventoryScreen creative) {
            return menu == creative.getMenu() || menu == minecraft.player.inventoryMenu ? open : null;
        }
        if (open instanceof AbstractContainerScreen<?> screen && screen.getMenu() == menu) return screen;
        // the lectern is a book screen, not a container screen
        if (open instanceof LecternScreen lectern && lectern.getMenu() == menu) return lectern;
        return null;
    }

    private static ContainerState capture(Minecraft minecraft, Screen screen) {
        AbstractContainerMenu menu = minecraft.player.containerMenu;

        // No server container open. Closing is caught here too: whoever closes it,
        // containerMenu goes back to inventoryMenu. The E inventory is client-only, so check the screen.
        if (menu == null || menu == minecraft.player.inventoryMenu || menu.containerId == 0) {
            if (screen instanceof CreativeModeInventoryScreen creative) return captureCreative(minecraft, creative);
            if (screen instanceof InventoryScreen) {
                return snapshot(minecraft, minecraft.player.inventoryMenu, 0, ContainerState.PLAYER_INVENTORY, screen.getTitle(), null, null, null);
            }
            return null;
        }

        MenuType<?> type;
        try {
            type = menu.getType();
        } catch (UnsupportedOperationException e) {
            return null; // horse inventory and such, no MenuType: Flashback shows those itself
        }
        Identifier typeId = BuiltInRegistries.MENU.getKey(type);
        if (typeId == null) return null;

        Component title = screen != null ? screen.getTitle() : Component.empty();

        MerchantState merchant = null;
        if (menu instanceof MerchantMenu merchantMenu) {
            // the selected trade and the scroll position only exist on the screen
            int selected = screen instanceof MerchantScreen merchantScreen ? merchantScreen.shopItem : 0;
            int scroll = screen instanceof MerchantScreen merchantScreen ? merchantScreen.scrollOff : 0;
            merchant = new MerchantState(merchantMenu.getOffers().copy(), merchantMenu.getTraderXp(), merchantMenu.getTraderLevel(),
                                         merchantMenu.showProgressBar(), merchantMenu.canRestock(), selected, scroll);
        }

        StonecutterState stonecutter = null;
        if (menu instanceof StonecutterMenu stonecutterMenu) {
            float scrollOffs = screen instanceof StonecutterScreen s ? s.scrollOffs : 0;
            int startIndex = screen instanceof StonecutterScreen s ? s.startIndex : 0;
            stonecutter = new StonecutterState(stonecutterMenu.getVisibleRecipes().entries().stream()
                .map(entry -> entry.recipe().optionDisplay()).toList(), scrollOffs, startIndex);
        }

        return snapshot(minecraft, menu, menu.containerId, typeId, title, merchant, stonecutter, null);
    }

    private static ContainerState captureCreative(Minecraft minecraft, CreativeModeInventoryScreen screen) {
        Identifier tab = BuiltInRegistries.CREATIVE_MODE_TAB.getKey(CreativeModeInventoryScreen.selectedTab);
        if (tab == null) return null;
        String search = screen.searchBox != null ? screen.searchBox.getValue() : "";
        return snapshot(minecraft, screen.getMenu(), 0, ContainerState.CREATIVE_INVENTORY, screen.getTitle(),
                        null, null, new CreativeState(tab, screen.scrollOffs, search));
    }

    private static ContainerState snapshot(Minecraft minecraft, AbstractContainerMenu menu, int containerId, Identifier typeId,
                                           Component title, MerchantState merchant, StonecutterState stonecutter, CreativeState creative) {
        List<ItemStack> items = new ArrayList<>(menu.slots.size());
        for (Slot slot : menu.slots) {
            items.add(slot.getItem().copy());
        }

        int[] data = new int[menu.dataSlots.size()];
        for (int i = 0; i < data.length; i++) {
            data[i] = menu.dataSlots.get(i).get();
        }

        ContainerState.Experience experience = new ContainerState.Experience(
            minecraft.player.experienceLevel, minecraft.player.experienceProgress, minecraft.player.totalExperience);

        return new ContainerState(containerId, typeId, title, List.copyOf(items), menu.getCarried().copy(), data,
                                  merchant, experience, stonecutter, creative);
    }
}
