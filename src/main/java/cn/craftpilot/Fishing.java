package cn.craftpilot;

import net.minecraft.client.Minecraft;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.tags.FluidTags;
import cn.craftpilot.mixin.HookAccess;

/** Only aim over loaded source water from the current safe bank, and count inventory evidence. */
final class Fishing implements RunStep {
    private final int goal;
    private int ticks,wait,initial=-1,caught;
    private boolean cast;
    private int sector,dryTicks;private net.minecraft.core.BlockPos chosen;
    private static boolean open(Minecraft m,net.minecraft.core.BlockPos q){
        if(Atlas.forbidden(q))return false;
        for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++){
            var b=q.offset(x,0,z);
            if(!m.level.isLoaded(b)||!m.level.getFluidState(b).is(FluidTags.WATER)||!m.level.getFluidState(b).isSource()
                ||!m.level.getFluidState(b.below()).is(FluidTags.WATER)||!m.level.getBlockState(b.above()).isAir()
                ||!m.level.getBlockState(b.above(2)).isAir())return false;
        }
        return m.level.getEntities(m.player,new net.minecraft.world.phys.AABB(q).inflate(2,2,2),e->e.isAlive()).isEmpty();
    }
    private boolean findWater(Minecraft m){
        var p=m.player;var eye=p.getEyePosition();
        if(chosen!=null){
            if(!open(m,chosen)){chosen=null;return false;}
            var delta=net.minecraft.world.phys.Vec3.atCenterOf(chosen).subtract(eye);
            if(!Combat.clear(m,eye,eye.add(delta.scale(.93)))||Vitals.blocked(m,null,eye,eye.add(delta)))throw new IllegalStateException("钓线被遮挡或有友方靠近");
            Combat.face(m,delta);return true;
        }
        for(int i=0;i<6&&sector<60;i++,sector++){
            double a=Math.toRadians(p.getYRot()+(sector%2==0?1:-1)*((sector+1)/2)*6);
            var ray=new net.minecraft.world.phys.Vec3(-Math.sin(a),-.27,Math.cos(a)).normalize();
            var h=m.level.clip(new ClipContext(eye,eye.add(ray.scale(22)),ClipContext.Block.COLLIDER,ClipContext.Fluid.SOURCE_ONLY,p));
            if(h.getType()!=HitResult.Type.BLOCK||!open(m,h.getBlockPos())||Vitals.blocked(m,null,eye,h.getLocation()))continue;
            if(h.getLocation().distanceToSqr(eye)<16||h.getLocation().distanceToSqr(eye)>225)continue;
            chosen=h.getBlockPos().immutable();Combat.face(m,h.getLocation().subtract(eye));wait=2;return false;
        }
        if(sector>=60)throw new IllegalStateException("岸边没有可见的开阔深水，请换钓点");
        return false;
    }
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
        if(Combat.threat(m))throw new IllegalStateException("钓点附近出现威胁");
        if(initial<0)initial=fish(m);
        caught=fish(m)-initial;
        if(caught>=goal)return true;
        if(wait-->0)return false;
        if(!cast){
            if(p.fishing!=null)throw new IllegalStateException("已有鱼漂，请手动收杆");
            if(!Combat.equip(m,"fishing_rod"))return false;
            if(Vitals.worn(p.getMainHandItem()))throw new IllegalStateException("鱼竿耐久不足，请先更换");
            if(ProtectedStacks.locked(p.getMainHandItem()))throw new IllegalStateException("鱼竿已锁定");
            if(!findWater(m))return false;
            if(!m.gameMode.useItem(p,InteractionHand.MAIN_HAND).consumesAction())throw new IllegalStateException("未能抛竿");
            cast=true;wait=30;return false;
        }
        if(p.fishing==null||p.fishing.getHookedIn()!=null||!SurvivalHands.item(p.getMainHandItem()).equals("fishing_rod"))
            throw new IllegalStateException("鱼漂丢失、挂到实体或鱼竿已切换");
        if(!p.fishing.isInWater()&&++dryTicks>80)throw new IllegalStateException("鱼漂未落入开阔水面，已停止");
        if(p.fishing.isInWater())dryTicks=0;
        if(((HookAccess)p.fishing).craftpilot$isBiting()){
            m.gameMode.useItem(p,InteractionHand.MAIN_HAND);cast=false;wait=30;
        }
        return false;
    }
}
