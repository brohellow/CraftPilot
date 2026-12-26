package cn.craftpilot;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.*;
import net.minecraft.world.InteractionHand;

/** Explicit transfer only. No direct passenger edits or teleportation. */
final class VillagerTransport implements RunStep {
    private final boolean unload;
    private AbstractBoat boat;private Villager rider;private Vec3 origin;private int ticks,hits;
    private String message="核对村民与船";
    VillagerTransport(boolean unload){this.unload=unload;}
    public String status(){return message;}
    public void cancel(Minecraft m){m.options.keyLeft.setDown(false);m.options.keyRight.setDown(false);m.options.keyUp.setDown(false);}
    private static boolean plain(AbstractBoat b){
        String id=Combat.id(b);return !b.isLeashed()&&!b.hasCustomName()&&!id.contains("chest")&&(id.endsWith("_boat")||id.endsWith("_raft"));
    }
    private void verifyBank(Minecraft m){
        var q=boat.blockPosition();
        if(!boat.onGround()||boat.isInWater()||boat.getDeltaMovement().lengthSqr()>.001)throw new IllegalStateException("只在安全的干燥平地拆船");
        for(var b:BlockPos.betweenClosed(q.offset(-1,0,-1),q.offset(1,0,1)))
            if(!m.level.isLoaded(b)||!Combat.floor(m,b)||Atlas.forbidden(b))throw new IllegalStateException("请在完整的 3×3 平地卸客");
        if(!m.level.getEntitiesOfClass(LivingEntity.class,new AABB(q).inflate(2.5),e->e!=m.player&&e!=rider&&e.isAlive()).isEmpty())
            throw new IllegalStateException("请先清空卸客区域");
    }
    public boolean tick(Minecraft m){
        var p=m.player;
        if(++ticks>240||p.isCreative()||Combat.threat(m)||!p.getMainHandItem().isEmpty())throw new IllegalStateException("村民接送需空手、安全且在时限内");
        if(boat==null){
            if(unload){
                if(!(m.hitResult instanceof EntityHitResult h)||!(h.getEntity() instanceof AbstractBoat b)||!plain(b)||p.isPassenger()||
                    b.getPassengers().size()!=1||!(b.getPassengers().getFirst() instanceof Villager v)||v.isBaby())
                    throw new IllegalStateException("请下船后空手对准仅有一名成年村民的普通船");
                boat=b;rider=v;verifyBank(m);
            }else{
                if(!(p.getVehicle() instanceof AbstractBoat b)||!plain(b)||b.getControllingPassenger()!=p||b.getPassengers().size()!=1||
                    !(m.hitResult instanceof EntityHitResult h)||!(h.getEntity() instanceof Villager v)||v.isPassenger()||v.isBaby()||!p.hasLineOfSight(v))
                    throw new IllegalStateException("请坐在普通船驾驶位，空手对准岸边成年村民");
                boat=b;rider=v;
            }
            origin=boat.position();
        }
        if(!rider.isAlive()||rider.level()!=m.level||rider.position().distanceToSqr(origin)>64)throw new IllegalStateException("原村民已离开接送范围");
        if(unload&&!boat.isAlive()){
            if(hits==0||rider.isPassenger()||!rider.onGround()||rider.isInWater()||!new Navigator.Terrain(m.level).stand(rider.blockPosition())){
                if(ticks>180)throw new IllegalStateException("船已移除，尚未确认村民落地");return false;
            }
            Atlas.mark(m,"卸客点",rider.blockPosition(),false);message="已核实原村民安全落地 · 1 人";return true;
        }
        if(!boat.isAlive()||!plain(boat)||boat.position().distanceToSqr(origin)>25)throw new IllegalStateException("船只或位置发生变化");
        if(unload){
            if(boat.getPassengers().size()!=1||!boat.getPassengers().contains(rider)||!p.isWithinEntityInteractionRange(boat,0)||!p.hasLineOfSight(boat))
                throw new IllegalStateException("乘客或接触距离已变，停止拆船");
            verifyBank(m);
            if(ticks%10!=1||p.getAttackStrengthScale(.5f)<.99f)return false;
            if(++hits>8)throw new IllegalStateException("船只未移除，请检查现场");
            var eye=p.getEyePosition();var box=boat.getBoundingBox();Vec3 side=null;
            for(double dx:new double[]{-.42,.42})for(double dz:new double[]{-.42,.42}){
                var point=box.getCenter().add(dx*box.getXsize(),-.12,dz*box.getZsize());var line=box.clip(eye,point);
                if(line.isPresent()&&rider.getBoundingBox().inflate(.15).clip(eye,line.get()).isEmpty()&&Combat.clear(m,eye,line.get()))side=line.get();
            }
            if(side==null)throw new IllegalStateException("村民挡住船身，请换一侧操作");
            Combat.face(m,side.subtract(eye));m.gameMode.attack(p,boat);p.swing(InteractionHand.MAIN_HAND);
            message="按明确指令拆除普通船 · 核对乘客";return false;
        }
        if(p.getVehicle()!=boat||boat.getControllingPassenger()!=p||!p.hasLineOfSight(rider))throw new IllegalStateException("船只驾驶权或村民视线丢失");
        if(boat.getPassengers().contains(rider)){cancel(m);message="已核实指定村民上船 · 1 人";return true;}
        if(boat.getPassengers().size()!=1||rider.isPassenger()||boat.distanceToSqr(rider)>20)throw new IllegalStateException("村民不在 4 格接送范围内或船位已变");
        if(!m.level.getEntitiesOfClass(LivingEntity.class,boat.getBoundingBox().expandTowards(rider.position().subtract(boat.position())).inflate(.75),
            e->e!=rider&&e!=p&&e.isAlive()).isEmpty())throw new IllegalStateException("接送路径上还有其他生物");
        var delta=rider.position().subtract(boat.position());var step=BlockPos.containing(boat.position().add(delta.normalize().scale(.8)));
        boolean water=m.level.getFluidState(step).is(net.minecraft.tags.FluidTags.WATER)||m.level.getFluidState(step.below()).is(net.minecraft.tags.FluidTags.WATER);
        if(!m.level.isLoaded(step)||Atlas.forbidden(step)||!water&&!Combat.floor(m,step))throw new IllegalStateException("靠岸路径受阻");
        float yaw=(float)Math.toDegrees(Math.atan2(-delta.x,delta.z));float diff=Mth.wrapDegrees(yaw-boat.getYRot());
        m.options.keyLeft.setDown(diff< -9);m.options.keyRight.setDown(diff>9);
        m.options.keyUp.setDown(Math.abs(diff)<15&&boat.getDeltaMovement().horizontalDistance()<.07);message="低速靠近，等待村民自然上船";return false;
    }
}
