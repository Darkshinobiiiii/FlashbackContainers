package me.dinaster85.flashbackcontainers.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import me.dinaster85.flashbackcontainers.PhantomContainerRenderer;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(CreativeModeInventoryScreen.class)
public class MixinCreativeModeInventoryScreen {

    // the inventory tab shows the local player, in a replay show the one who recorded
    @WrapOperation(
        method = "extractBackground",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/screens/inventory/InventoryScreen;extractEntityInInventoryFollowsMouse(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIIIIFFFLnet/minecraft/world/entity/LivingEntity;)V"),
        require = 1
    )
    private void showRecordedPlayer(GuiGraphicsExtractor graphics, int x0, int y0, int x1, int y1, int size, float offsetY, float mouseX, float mouseY, LivingEntity entity, Operation<Void> original) {
        if (PhantomContainerRenderer.isRendering()) {
            entity = PhantomContainerRenderer.previewEntity();
            if (entity == null) return;
        }
        original.call(graphics, x0, y0, x1, y1, size, offsetY, mouseX, mouseY, entity);
    }
}
