package me.dinaster85.flashbackcontainers;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

// The vanilla creative screen works directly on the local player (its open menu, inventory and hotbar)
// and on the selected tab, which is a static. In a replay the local player is the viewer, so all of
// that is saved before drawing and put back right after.
final class CreativeSandbox {

    // what the drawn screen's slots are currently set up for
    private static CreativeModeInventoryScreen laidOutScreen;
    private static CreativeModeTab laidOutTab;
    private static String laidOutSearch;

    private final Minecraft minecraft;
    private final LocalPlayer viewer;
    private final CreativeModeInventoryScreen screen;
    private final AbstractContainerMenu viewerMenu;
    private final CreativeModeTab viewerTab;
    private final boolean instabuild;
    private CreativeModeTab target;
    private final ItemStack carried;
    private final List<ItemStack> inventory = new ArrayList<>();

    private CreativeSandbox(Minecraft minecraft, CreativeModeInventoryScreen screen) {
        this.minecraft = minecraft;
        this.viewer = minecraft.player;
        this.screen = screen;
        this.viewerMenu = viewer.containerMenu;
        this.viewerTab = CreativeModeInventoryScreen.selectedTab;
        this.instabuild = viewer.getAbilities().instabuild;
        this.carried = viewer.inventoryMenu.getCarried().copy();
        Inventory real = viewer.getInventory();
        for (int i = 0; i < real.getContainerSize(); i++) {
            inventory.add(real.getItem(i).copy());
        }
        viewer.getAbilities().instabuild = true; // otherwise init() opens the survival inventory
    }

    // the constructor makes its menu the player's open one
    static CreativeModeInventoryScreen create(Minecraft minecraft) {
        LocalPlayer viewer = minecraft.player;
        AbstractContainerMenu open = viewer.containerMenu;
        try {
            return new CreativeModeInventoryScreen(viewer, minecraft.level.enabledFeatures(), true);
        } finally {
            viewer.containerMenu = open;
        }
    }

    static CreativeSandbox enter(Minecraft minecraft, CreativeModeInventoryScreen screen, CreativeState state) {
        CreativeSandbox sandbox = new CreativeSandbox(minecraft, screen);
        CreativeModeTab tab = BuiltInRegistries.CREATIVE_MODE_TAB.getValue(state.tab());
        sandbox.target = tab != null ? tab : sandbox.viewerTab;
        // selectTab() must see the tab the slots are laid out for, to undo the inventory tab's layout
        CreativeModeInventoryScreen.selectedTab = laidOutScreen == screen ? laidOutTab : sandbox.target;
        return sandbox;
    }

    // init() starts listening to the viewer's inventory, which nothing here wants
    void afterInit() {
        viewer.inventoryMenu.removeSlotListener(screen.listener);
        laidOutScreen = null;
    }

    void fill(ContainerState state) {
        CreativeState creative = state.creative();
        if (laidOutScreen != screen || laidOutTab != target || !Objects.equals(laidOutSearch, creative.search())) {
            if (screen.searchBox != null) screen.searchBox.setValue(creative.search());
            screen.selectTab(target);
            laidOutScreen = screen;
            laidOutTab = target;
            laidOutSearch = creative.search();
        }
        screen.scrollOffs = creative.scrollOffs();

        AbstractContainerMenu menu = screen.getMenu();
        int count = Math.min(state.items().size(), menu.slots.size());
        for (int i = 0; i < count; i++) {
            menu.getSlot(i).set(state.items().get(i).copy());
        }
        menu.setCarried(state.carried().copy());
    }

    void exit() {
        Inventory real = viewer.getInventory();
        for (int i = 0; i < inventory.size(); i++) {
            real.setItem(i, inventory.get(i));
        }
        viewer.inventoryMenu.setCarried(carried);
        viewer.containerMenu = viewerMenu;
        viewer.getAbilities().instabuild = instabuild;
        CreativeModeInventoryScreen.selectedTab = viewerTab;
    }
}
