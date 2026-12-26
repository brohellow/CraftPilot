package cn.craftpilot;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.*;
import net.minecraft.world.phys.*;

final class PointAction implements RunStep {
    static final Map<String,String> names=Map.of("搜索末地船并取回鞘翅","elytra","取回这副鞘翅","elytra","跟着它","track","跟随它","track","走到这里","go","到这里","go","放这里","place","放在这里","place");
    private final String op;
    private final Object level;
    private final Mob mob;
    private final BlockHitResult hit;
    private final net.minecraft.world.level.block.state.BlockState support;
    private final net.minecraft.world.item.ItemStack hand;
    private BlockPos target;
    private Navigator path;
    private int age,placed;
    PointAction(Minecraft m,String op){
        this.op=op;level=m.level;hand=m.player.getMainHandItem().copy();
        if(op.equals("track")){
            if(!(m.hitResult instanceof EntityHitResult e)||!(e.getEntity() instanceof Mob a)||!a.isAlive())throw new IllegalStateException("请对准要跟随的生物");
            mob=a;hit=null;support=null;
        }else{
            if(!(m.hitResult instanceof BlockHitResult b)||b.getType()!=HitResult.Type.BLOCK)throw new IllegalStateException("请对准方块的目标面");
            hit=b;mob=null;support=m.level.getBlockState(b.getBlockPos());
            target=b.getBlockPos().relative(b.getDirection());
            if(op.equals("place")&&!(hand.getItem() instanceof BlockItem bi&&Set.of(Blocks.DIRT,Blocks.COBBLESTONE,Blocks.STONE,Blocks.OAK_PLANKS,Blocks.GLASS).contains(bi.getBlock())))
                throw new IllegalStateException("请手持泥土、圆石、石头、橡木板或玻璃");
        }
    }
    public void cancel(Minecraft m){if(path!=null)path.cancel(m);path=null;}
    public String status(){return switch(op){case "track"->"跟随指定生物 "+Math.min(age/20,20)+"/20秒";case "place"->"核对指定面的放置结果";default->"走到指定位置";};}
    public boolean tick(Minecraft m){
        var p=m.player;
        if(level!=m.level||++age>600||Combat.threat(m))throw new IllegalStateException("指向任务超时或环境变化");
        if(mob!=null){
            if(!mob.isAlive()||m.level.getEntity(mob.getId())!=mob||mob.distanceToSqr(p)>400||Atlas.forbidden(mob.blockPosition()))throw new IllegalStateException("指定生物已失联或越界");
            if(age>=400)return true;
            if(mob.distanceToSqr(p)<=9){cancel(m);return false;}
            if(path==null||age%10==0&&target.distSqr(mob.blockPosition())>4){
                cancel(m);target=mob.blockPosition().immutable();path=new Navigator(target,2);
            }
            if(path.tick(m))cancel(m);return false;
        }
        if(!m.level.isLoaded(target)||Atlas.forbidden(target)||Atlas.forbidden(hit.getBlockPos())||m.level.getBlockState(hit.getBlockPos())!=support)
            throw new IllegalStateException("目标或支撑已变化");
        if(op.equals("go")){
            if(!new Navigator.Terrain(m.level).stand(target))throw new IllegalStateException("指定面旁无法站立，请对准地面上表面");
            if(path==null)path=new Navigator(target,0);
            return path.tick(m);
        }
        var stack=p.getMainHandItem();
        if(placed>0){
            if(m.level.getBlockState(target).is(((BlockItem)hand.getItem()).getBlock())&&(p.getAbilities().instabuild||
                (hand.getCount()==1&&stack.isEmpty())||(net.minecraft.world.item.ItemStack.isSameItemSameComponents(stack,hand)&&stack.getCount()==hand.getCount()-1)))return true;
            if(age-placed>30)throw new IllegalStateException("未确认指定位置的放置结果，已停止");
            return false;
        }
        if(!m.level.getBlockState(target).isAir()||!m.level.getWorldBorder().isWithinBounds(target)||!m.level.getEntities((net.minecraft.world.entity.Entity)null,new AABB(target),e->e.isAlive()).isEmpty()||
            !net.minecraft.world.item.ItemStack.matches(hand,stack)||ProtectedStacks.locked(stack)||Workshop.usable(m,SurvivalHands.item(stack))<1||
            support.hasBlockEntity()||support.isSignalSource()||!support.isCollisionShapeFullBlock(m.level,hit.getBlockPos())||
            p.getEyePosition().distanceTo(hit.getLocation())>p.blockInteractionRange()||
            !(m.hitResult instanceof BlockHitResult live)||live.getType()!=HitResult.Type.BLOCK||!live.getBlockPos().equals(hit.getBlockPos())||live.getDirection()!=hit.getDirection())
            throw new IllegalStateException("准星、手持或落点不满足放置要求");
        SurvivalHands.use(m,hit);placed=age;return false;
    }
}
