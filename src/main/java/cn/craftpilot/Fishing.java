package cn.craftpilot;

import net.minecraft.client.Minecraft;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.tags.FluidTags;
import cn.craftpilot.mixin.HookAccess;

/** Cast only when the player is already facing open water. Count actual fish in inventory. */
final class Fishing implements RunStep {
    private final int goal;
    private int ticks,wait,initial=-1,caught;
    private boolean cast;
    Fishing(int n){goal=n;}
    public String status(){return "钓鱼 "+caught+"/"+goal+(cast?" · 等待咬钩":" · 检查水面");}
    private static int fish(Minecraft m){
        return Workshop.count(m,"cod")+Workshop.count(m,"salmon")+Workshop.count(m,"pufferfish")+Workshop.count(m,"tropical_fish");
    }
    public void cancel(Minecraft m){
        if(cast&&m.player!=null&&m.player.fishing!=null&&SurvivalHands.item(m.player.getMainHandItem()).equals("fishing_rod")){
            var inv=m.player.getInventory();inv.setSelectedSlot((inv.getSelectedSlot()+1)%9);
        }
        cast=false;
    }
    public boolean tick(Minecraft m){
        var p=m.player;
        if(++ticks>6000||!p.onGround()||p.isInWater())throw new IllegalStateException("请站在安全岸边朝向水面");
        if(initial<0)initial=fish(m);
        caught=fish(m)-initial;
        if(caught>=goal)return true;
        if(wait-->0)return false;
        if(!cast){
            if(p.fishing!=null)throw new IllegalStateException("已有鱼漂，请手动收杆");
            if(!Combat.equip(m,"fishing_rod"))return false;
            if(Vitals.worn(p.getMainHandItem()))throw new IllegalStateException("鱼竿耐久不足，请先更换");
            var eye=p.getEyePosition();
            var hit=m.level.clip(new ClipContext(eye,eye.add(p.getLookAngle().scale(22)),ClipContext.Block.COLLIDER,ClipContext.Fluid.SOURCE_ONLY,p));
            if(hit.getType()!=HitResult.Type.BLOCK||!m.level.getFluidState(hit.getBlockPos()).is(FluidTags.WATER))
                throw new IllegalStateException("请先将准星对准开阔水面");
            if(!m.gameMode.useItem(p,InteractionHand.MAIN_HAND).consumesAction())throw new IllegalStateException("未能抛竿");
            cast=true;wait=30;return false;
        }
        if(p.fishing==null||p.fishing.getHookedIn()!=null||!SurvivalHands.item(p.getMainHandItem()).equals("fishing_rod"))
            throw new IllegalStateException("鱼漂丢失、挂到实体或鱼竿已切换");
        if(((HookAccess)p.fishing).craftpilot$isBiting()){
            m.gameMode.useItem(p,InteractionHand.MAIN_HAND);cast=false;wait=30;
        }
        return false;
    }
}
