package cn.craftpilot.smoke;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
@Mixin(Minecraft.class)
abstract class CheckMixin {
    // Keep the isolated game simulation running when the desktop is in use. No OS input is injected.
    @Inject(method="isWindowActive",at=@At("HEAD"),cancellable=true)
    private void simulatedFocus(org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<Boolean> ci){
        if(Boolean.getBoolean("pilot.sandbox") && Boolean.getBoolean("pilot.backgroundTest")
             && new java.io.File(".").getAbsolutePath().contains("pilot-sandbox-"))ci.setReturnValue(true);
    }
    @Inject(method="tick",at=@At("TAIL"))
    private void smoke(CallbackInfo ci){cn.craftpilot.Smoke.run((Minecraft)(Object)this);}
}

