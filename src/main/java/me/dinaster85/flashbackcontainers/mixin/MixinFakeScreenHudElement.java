package me.dinaster85.flashbackcontainers.mixin;

import com.moulberry.flashback.screen.FakeScreenHudElement;
import me.dinaster85.flashbackcontainers.PhantomContainerRenderer;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// Flashback 0.50's own container playback, see PhantomContainerRenderer#replacesFlashbackScreen
@Mixin(value = FakeScreenHudElement.class, remap = false)
public class MixinFakeScreenHudElement {

    @Inject(
        method = "extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/DeltaTracker;)V",
        at = @At("HEAD"),
        cancellable = true,
        require = 0
    )
    private void hideWhileWeDraw(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        FakeScreenHudElement self = (FakeScreenHudElement) (Object) this;
        if (PhantomContainerRenderer.replacesFlashbackScreen(self.fakeScreen())) ci.cancel();
    }
}
