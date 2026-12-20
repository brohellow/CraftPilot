package cn.craftpilot.smoke;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
@Mixin(Minecraft.class)
abstract class CheckMixin {
    @Inject(method="tick",at=@At("TAIL"))
    private void smoke(CallbackInfo ci){cn.craftpilot.Smoke.run((Minecraft)(Object)this);}
}
