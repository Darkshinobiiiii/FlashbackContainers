package me.dinaster85.flashbackcontainers;

import com.mojang.authlib.GameProfile;
import com.mojang.blaze3d.platform.cursor.CursorType;
import com.moulberry.flashback.Flashback;
import com.moulberry.flashback.povstate.CursorSprites;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.BeaconScreen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.gui.screens.inventory.HorseInventoryScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.gui.screens.inventory.LecternScreen;
import net.minecraft.client.gui.screens.inventory.MerchantScreen;
import net.minecraft.client.gui.screens.inventory.NautilusInventoryScreen;
import net.minecraft.client.gui.screens.inventory.SmithingScreen;
import net.minecraft.client.gui.screens.inventory.StonecutterScreen;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.inventory.StonecutterMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.SelectableRecipe;
import net.minecraft.world.item.crafting.StonecutterRecipe;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

// Draws a real vanilla container screen over the HUD without opening it,
// so textures, titles and resource packs look exactly like in the game.
public class PhantomContainerRenderer {

    private static final int NO_MOUSE = -1000; // far off screen: no highlight, no tooltip

    private static Screen screen; // a container screen, the lectern or the creative inventory
    private static AbstractContainerMenu menu;
    private static ContainerState screenState;
    private static ContainerState appliedState;
    private static long appliedVersion = -1;
    private static int laidOutWidth = -1;
    private static int laidOutHeight = -1;
    private static final ItemAnimator animator = new ItemAnimator();
    private static final Set<Identifier> brokenMenuTypes = new HashSet<>();

    private static long ticks = 0; // only counts while the replay is playing, used for animations
    private static List<ActionContainerMouse.Point> mousePath; // mouse during the current tick
    private static long mouseJump;

    private static boolean rendering = false;
    private static boolean mouseShown = false;

    public static boolean isRendering() { return rendering; }
    public static boolean isMouseShown() { return rendering && mouseShown; }
    public static boolean isTooltipShown() { return isMouseShown() && ContainersConfig.get().showTooltips; }

    public static LivingEntity previewEntity() {
        return Minecraft.getInstance().getCameraEntity() instanceof LivingEntity living ? living : null;
    }

    public static void clientTick(Minecraft minecraft) {
        if (Flashback.isInReplay() && minecraft.level != null && minecraft.level.tickRateManager().runsNormally()) {
            ticks++;
            // the smithing table cycles the hints in its empty slots (ingot outline etc.) here
            if (screen instanceof SmithingScreen smithing) smithing.containerTick();
        }

        // The replay server sets the mouse on its own ticks, which are out of phase with the
        // client's. Exactly one of its ticks is taken per client tick, so the cursor moves evenly.
        if (!PlaybackState.hasMouse()) {
            mousePath = null;
            return;
        }
        PlaybackState.Mouse next = PlaybackState.nextMouse();
        if (next == null) {
            // nothing new: stand still at the last point
            if (mousePath != null) mousePath = List.of(mousePath.getLast(), mousePath.getLast());
            return;
        }

        if (mousePath == null || mouseJump != next.jumpId()) {
            // first point or a seek: don't glide there from somewhere else
            mousePath = List.of(next.points().getLast(), next.points().getLast());
        } else if (next.points().size() == 1) {
            // replays from 0.2.0 - 0.3.0 have one point per tick
            mousePath = List.of(mousePath.getLast(), next.points().getFirst());
        } else if (Flashback.getConfig().advanced.disableIncreasedFirstPersonUpdates) {
            mousePath = List.of(next.points().getFirst(), next.points().getLast());
        } else {
            mousePath = next.points();
        }
        mouseJump = next.jumpId();
    }

    private static ActionContainerMouse.Point mouseAt(float partialTick) {
        float amount = partialTick * (mousePath.size() - 1);
        int index = Math.min((int) amount, mousePath.size() - 1);
        ActionContainerMouse.Point from = mousePath.get(index);
        if (index + 1 >= mousePath.size()) return from;

        ActionContainerMouse.Point to = mousePath.get(index + 1);
        float t = amount - index;
        return new ActionContainerMouse.Point(from.x() + (to.x() - from.x()) * t, from.y() + (to.y() - from.y()) * t);
    }

    // Flashback 0.50 draws recorded containers too. In a replay recorded with this addon ours replaces
    // theirs, otherwise both would be on screen with two cursors. Horse and nautilus inventories,
    // chat and the death screen stay Flashback's, and so does everything in other replays.
    public static boolean replacesFlashbackScreen(Screen flashbackScreen) {
        if (!(flashbackScreen instanceof AbstractContainerScreen<?>)) return false;
        if (flashbackScreen instanceof HorseInventoryScreen || flashbackScreen instanceof NautilusInventoryScreen) return false;
        if (!PlaybackState.isRecordedReplay()) return false;

        PlaybackState.Snapshot snapshot = PlaybackState.get();
        if (snapshot == null) return false;
        Entity camera = Minecraft.getInstance().getCameraEntity();
        if (camera == null || camera.getId() != snapshot.localPlayerId()) return false;
        return snapshot.state() == null || !brokenMenuTypes.contains(snapshot.state().menuType());
    }

    // for the automated test: the menu type on screen, null if nothing is drawn
    public static Identifier shownMenuType() {
        return screen != null && screenState != null ? screenState.menuType() : null;
    }

    public static Set<Identifier> brokenMenuTypes() {
        return Set.copyOf(brokenMenuTypes);
    }

    // called at the end of Hud#extractHotbarAndDecorations, so only when the hotbar is shown
    public static void extract(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
        if (!Flashback.isInReplay()) {
            discard();
            return;
        }

        PlaybackState.Snapshot snapshot = PlaybackState.get();
        if (snapshot == null || snapshot.state() == null) {
            discard();
            return;
        }

        // we only know the containers of the player who recorded
        Minecraft minecraft = Minecraft.getInstance();
        Entity camera = minecraft.getCameraEntity();
        if (camera == null || camera.getId() != snapshot.localPlayerId()) return;

        ContainerState state = snapshot.state();
        if (brokenMenuTypes.contains(state.menuType())) return;

        boolean newWindow = screen == null || !state.sameWindow(screenState);
        if (newWindow) {
            discard();
            screen = createScreen(minecraft, state);
            screenState = state;
            if (screen == null) {
                brokenMenuTypes.add(state.menuType());
                return;
            }
        }

        ContainersConfig config = ContainersConfig.get();
        float partialTick = deltaTracker.getGameTimeDeltaPartialTick(false);
        float now = ticks + partialTick;

        PossessedPlayerData viewerData = PossessedPlayerData.apply(minecraft, state);
        CreativeSandbox sandbox = null;
        CursorType viewerCursor = graphics.pendingCursor;
        rendering = true;
        try {
            if (screen instanceof CreativeModeInventoryScreen creative) sandbox = CreativeSandbox.enter(minecraft, creative, state.creative());

            if (graphics.guiWidth() != laidOutWidth || graphics.guiHeight() != laidOutHeight) {
                laidOutWidth = graphics.guiWidth();
                laidOutHeight = graphics.guiHeight();
                screen.init(laidOutWidth, laidOutHeight);
                if (sandbox != null) sandbox.afterInit();
            }

            if (appliedVersion != snapshot.version()) {
                // only the numbers changed (burning furnace): leave the items and flying ones alone
                if (appliedVersion == -1 || !state.sameItems(appliedState)) {
                    boolean animate = config.animateItems && snapshot.animatable() && !newWindow && appliedVersion != -1;
                    updateItems(state, animate, config.showMouse, now);
                }
                updateData(state);
                appliedState = state;
                appliedVersion = snapshot.version();
            }
            // the creative slots belong to the viewer and are put back after every frame
            if (sandbox != null) sandbox.fill(state);

            int mouseX = NO_MOUSE;
            int mouseY = NO_MOUSE;
            float exactX = NO_MOUSE;
            float exactY = NO_MOUSE;
            mouseShown = config.showMouse && mousePath != null;
            if (mouseShown) {
                ActionContainerMouse.Point mouse = mouseAt(partialTick);
                exactX = ScreenOrigin.x(screen) + mouse.x();
                exactY = ScreenOrigin.y(screen) + mouse.y();
                mouseX = Math.round(exactX);
                mouseY = Math.round(exactY);
            }

            graphics.pendingCursor = CursorType.DEFAULT;
            screen.extractBackground(graphics, mouseX, mouseY, 0);
            screen.extractRenderState(graphics, mouseX, mouseY, 0);

            if (!animator.isEmpty() && screen instanceof AbstractContainerScreen<?> container) {
                graphics.nextStratum();
                graphics.pose().pushMatrix();
                try {
                    graphics.pose().translate(container.leftPos, container.topPos);
                    animator.extract(graphics, minecraft.font, menu, now);
                } finally {
                    graphics.pose().popMatrix();
                }
            }

            // vanilla draws the tooltip only for a real open screen
            if (isTooltipShown()) graphics.extractDeferredElements(mouseX, mouseY, partialTick);

            if (mouseShown) drawCursor(graphics, minecraft, exactX, exactY);

            // only now that the container is on screen, never after an error
            if (config.hideOtherHud) OtherHudHider.enable();
        }
        catch (Throwable t) {
            FlashbackContainers.LOGGER.error("Failed to draw container {} in replay, disabling it for this session", state.menuType(), t);
            brokenMenuTypes.add(state.menuType());
            discard();
        }
        finally {
            graphics.pendingCursor = viewerCursor; // never change the viewer's real cursor
            if (sandbox != null) sandbox.exit();
            if (viewerData != null) viewerData.restore();
            rendering = false;
            mouseShown = false;
        }
    }

    // Flashback's cursor picture, placed with the precision of real pixels instead of gui pixels
    private static void drawCursor(GuiGraphicsExtractor graphics, Minecraft minecraft, float x, float y) {
        float scale = minecraft.getWindow().getGuiScale();
        Identifier sprite = CursorSprites.fromCursorType(graphics.pendingCursor);
        graphics.nextStratum();
        graphics.pose().pushMatrix();
        try {
            graphics.pose().translate(x, y);
            graphics.pose().scale(1 / scale, 1 / scale);
            graphics.blitSprite(RenderPipelines.GUI_TEXTURED, sprite, -30, -30, 60, 60);
        } finally {
            graphics.pose().popMatrix();
        }
    }

    private static void updateData(ContainerState state) {
        int count = Math.min(state.data().length, menu.dataSlots.size());
        for (int i = 0; i < count; i++) {
            menu.setData(i, state.data()[i]);
        }

        // the beacon only updates its buttons in containerTick, which a never opened screen doesn't get
        if (screen instanceof BeaconScreen beacon) beacon.containerTick();
    }

    // after the items: changing the input slot makes the menu rebuild (and empty) its recipe list
    private static void updateRecipes(ContainerState state) {
        StonecutterState stonecutter = state.stonecutter();
        if (stonecutter == null || !(menu instanceof StonecutterMenu stonecutterMenu)) return;

        stonecutterMenu.recipesForInput = new SelectableRecipe.SingleInputSet<>(stonecutter.options().stream()
            .map(option -> new SelectableRecipe.SingleInputEntry<StonecutterRecipe>(
                Ingredient.of(Items.STONE), // only the result is drawn
                new SelectableRecipe<StonecutterRecipe>(option, Optional.empty())))
            .toList());

        if (screen instanceof StonecutterScreen stonecutterScreen) {
            stonecutterScreen.scrollOffs = stonecutter.scrollOffs();
            stonecutterScreen.startIndex = stonecutter.startIndex();
        }
    }

    // before the items: the trade slots look up the offers when they change
    private static void updateTrades(ContainerState state) {
        MerchantState merchant = state.merchant();
        if (merchant == null || !(PhantomContainerRenderer.menu instanceof MerchantMenu menu)) return;

        menu.setOffers(merchant.offers().copy());
        menu.setXp(merchant.xp());
        menu.setMerchantLevel(merchant.level());
        menu.setShowProgressBar(merchant.showProgress());
        menu.setCanRestock(merchant.canRestock());

        // The result slot is recalculated from the offers on every slot change, using this hint.
        // Without the selected trade, several trades for the same payment would give the wrong one or none.
        menu.setSelectionHint(merchant.selected());

        if (screen instanceof MerchantScreen merchantScreen) {
            merchantScreen.shopItem = merchant.selected();
            merchantScreen.scrollOff = merchant.scroll();
        }
    }

    private static void updateItems(ContainerState state, boolean animate, boolean mouseShown, float now) {
        if (screen instanceof CreativeModeInventoryScreen) return; // filled every frame by the sandbox
        animator.finishAll(menu);
        updateTrades(state);

        List<ItemStack> oldItems = new ArrayList<>(menu.slots.size());
        for (int i = 0; i < menu.slots.size(); i++) {
            oldItems.add(menu.getSlot(i).getItem().copy());
        }
        ItemStack oldCarried = menu.getCarried().copy();

        List<ItemStack> items = state.items();
        int count = Math.min(items.size(), menu.slots.size());
        for (int i = 0; i < count; i++) {
            menu.getSlot(i).set(items.get(i).copy());
        }
        menu.setCarried(state.carried().copy());
        updateRecipes(state);
        // the lectern screen follows the menu through a listener
        if (screen instanceof LecternScreen) menu.broadcastChanges();

        if (animate && screen instanceof AbstractContainerScreen<?>) animator.plan(menu, oldItems, oldCarried, state, mouseShown, now);
        else animator.reset();
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static Screen createScreen(Minecraft minecraft, ContainerState state) {
        if (minecraft.player == null || minecraft.level == null) return null;

        laidOutWidth = -1;
        laidOutHeight = -1;
        appliedVersion = -1;

        // A separate player / inventory, so filling the slots never touches anyone's real inventory
        if (state.menuType().equals(ContainerState.PLAYER_INVENTORY)) {
            RemotePlayer owner = new RemotePlayer(minecraft.level, new GameProfile(UUID.randomUUID(), "replay_inventory"));
            InventoryScreen inventoryScreen = new InventoryScreen(owner);
            menu = inventoryScreen.getMenu();
            return inventoryScreen;
        }

        if (state.menuType().equals(ContainerState.CREATIVE_INVENTORY)) {
            if (state.creative() == null) return null;
            CreativeModeInventoryScreen creative = CreativeSandbox.create(minecraft);
            menu = creative.getMenu();
            return creative;
        }

        MenuType<?> type = BuiltInRegistries.MENU.getValue(state.menuType());
        if (type == null) {
            FlashbackContainers.LOGGER.warn("Unknown menu type {} in replay", state.menuType());
            return null;
        }
        MenuScreens.ScreenConstructor constructor = MenuScreens.getConstructor(type);
        if (constructor == null) {
            FlashbackContainers.LOGGER.warn("No screen registered for menu type {}", state.menuType());
            return null;
        }

        try {
            Inventory inventory = new Inventory(minecraft.player, new EntityEquipment());
            AbstractContainerMenu created = type.create(state.containerId(), inventory);
            Screen result = constructor.create(created, inventory, state.title());
            if (result instanceof AbstractContainerScreen<?> || result instanceof LecternScreen) {
                menu = created;
                return result;
            }

            FlashbackContainers.LOGGER.warn("Screen for {} is not a container screen: {}", state.menuType(), result.getClass().getName());
        } catch (Throwable t) {
            FlashbackContainers.LOGGER.error("Could not create screen for menu type {}", state.menuType(), t);
        }
        return null;
    }

    // For JeiWarmup: init() fires Fabric's AFTER_INIT for a container screen, which starts JEI. Same guards as
    // drawing (no creative swap, recipe book closed). Never opened, drawn or removed(), so nothing else sees it
    // and the viewer's real inventory is not touched.
    static void warmUp(Minecraft minecraft) {
        RemotePlayer owner = new RemotePlayer(minecraft.level, new GameProfile(UUID.randomUUID(), "replay_inventory"));
        InventoryScreen dummy = new InventoryScreen(owner);
        boolean wasRendering = rendering;
        rendering = true;
        try {
            dummy.init(minecraft.getWindow().getGuiScaledWidth(), minecraft.getWindow().getGuiScaledHeight());
        } finally {
            rendering = wasRendering;
        }
    }

    public static void discard() {
        // no screen.removed(): it was never opened, and removed() would touch the viewer's player
        screen = null;
        menu = null;
        screenState = null;
        appliedState = null;
        appliedVersion = -1;
        laidOutWidth = -1;
        laidOutHeight = -1;
        animator.reset();
    }
}
