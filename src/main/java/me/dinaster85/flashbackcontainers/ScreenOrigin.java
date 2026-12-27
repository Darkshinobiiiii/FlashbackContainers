package me.dinaster85.flashbackcontainers;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;

// The mouse is stored relative to this point, so it lands on the same spot at any window size and gui scale
public final class ScreenOrigin {

    public static int x(Screen screen) {
        return screen instanceof AbstractContainerScreen<?> container ? container.leftPos : screen.width / 2;
    }

    public static int y(Screen screen) {
        return screen instanceof AbstractContainerScreen<?> container ? container.topPos : 0;
    }
}
