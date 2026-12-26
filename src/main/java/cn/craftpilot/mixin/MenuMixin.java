package cn.craftpilot.mixin;
import cn.craftpilot.MenuLens;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
@Mixin(AbstractContainerScreen.class)
abstract class MenuMixin {
    @Inject(method="extractRenderState",at=@At("TAIL"),require=0)
    private void pilotLens(GuiGraphicsExtractor g,int x,int y,float t,CallbackInfo ci){MenuLens.draw(g);}
}
