package cn.craftpilot.mixin;
import cn.craftpilot.Hud;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import net.minecraft.client.DeltaTracker;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
@Mixin(net.minecraft.client.gui.Hud.class)
abstract class HudMixin {
    @Inject(method="extractRenderState",at=@At("TAIL"),require=0)
    private void pilotHud(GuiGraphicsExtractor g,DeltaTracker t,CallbackInfo ci){Hud.draw(g);}
}
