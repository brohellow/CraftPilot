package cn.craftpilot.mixin; import cn.craftpilot.Pilot;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
@Mixin(Minecraft.class)
abstract class TickMixin {
    // Vanilla cancels the held mining action every tick when the mouse isn't held.
    @Inject(method="continueAttack",at=@At("HEAD"),cancellable=true)
    private void pilotMining(boolean held, CallbackInfo ci){
        if(Pilot.mining())ci.cancel();
    }
    @Inject(method="tick", at=@At("TAIL"))
    private void pilotTick(CallbackInfo ci) {
        Pilot.tick((Minecraft)(Object)this);
    }
}

