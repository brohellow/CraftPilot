package cn.craftpilot;

import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.*;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.*;

/** One straight gap with dry, verified banks. Dismantle only freshly observed self-placements in this world session. */
final class Footbridge implements RunStep {
    private static final List<String> PICKS=List.of("netherite_pickaxe","diamond_pickaxe","iron_pickaxe","stone_pickaxe","copper_pickaxe","wooden_pickaxe");
    record Deck(UUID player,String world,Direction dir,BlockPos from,BlockPos to,List<BlockPos> placed){}
    private static Deck recent;
    private static java.lang.ref.WeakReference<Object> level=new java.lang.ref.WeakReference<>(null);
    private final boolean undo;
    private Deck deck;
    private BlockPos support,pending,dig,step;
    private int wait,age,total,initial;
    private boolean moving,shift;
    private String message="核对桥面和两岸";
    Footbridge(boolean remove){undo=remove;}
    public boolean mining(){return dig!=null;}
    public String status(){return message;}
    void walk(Minecraft m,boolean down){if(moving||down)m.options.keyUp.setDown(down);moving=down;}
    void crouch(Minecraft m,boolean down){
        if(shift==down)return;
        m.options.keyShift.setDown(down);shift=down;
        if(!down&&m.options.keyShift.isDown())m.options.keyShift.setDown(true);
    }
    public void cancel(Minecraft m){
        walk(m,false);crouch(m,false);
        if(dig!=null&&m.gameMode!=null)m.gameMode.stopDestroyBlock();
    }
    void prepare(Minecraft m){
        var p=m.player;var grid=new Navigator.Terrain(m.level);
        var q=p.blockPosition().immutable();
        if(!p.onGround()||!grid.stand(q)||p.isCreative()||p.isPassenger()||p.isInWater()||p.isOnFire())throw new IllegalStateException("请站稳在安全岸边");
        support=q.below();
        if(undo){
            if(recent==null||recent.placed.isEmpty()||level.get()!=m.level||!recent.player.equals(p.getUUID())||!recent.world.equals(Journal.world(m)))
                throw new IllegalStateException("限本次进入世界后由方舟搭建的最近一座桥");
            deck=recent;
            if(!support.equals(deck.to)&&!deck.placed.contains(support))throw new IllegalStateException("请站在刚过桥的对岸边缘或这座桥上");
            if(!support.equals(deck.to)&&!support.equals(deck.placed.getLast()))throw new IllegalStateException("请先走到最后一块临时桥面，再向起点回拆");
            total=deck.placed.size();return;
        }
        var dir=p.getDirection();
        if(!m.level.getBlockState(support).isCollisionShapeFullBlock(m.level,support))throw new IllegalStateException("请从完整方块起桥");
        if(Math.abs(p.position().subtract(Vec3.atBottomCenterOf(q)).dot(dir.getClockWise().getUnitVec3()))>.25)throw new IllegalStateException("请对齐起点中央");
        for(int i=1;i<=13;i++){
            var b=support.relative(dir,i);
            if(Atlas.forbidden(b)||Atlas.forbidden(b.above())||!m.level.isLoaded(b)||!m.level.getWorldBorder().isWithinBounds(b))
                throw new IllegalStateException("路线触及禁区或未加载区域");
            if(grid.stand(b.above())&&m.level.getBlockState(b).isCollisionShapeFullBlock(m.level,b)){
                if(i==1)throw new IllegalStateException("前方没有缺口");
                total=i-1;
                if(Workshop.usable(m,"cobblestone")<total)throw new IllegalStateException("搭桥需要 "+total+" 块可用圆石");
                deck=new Deck(p.getUUID(),Journal.world(m),dir,support,b,new ArrayList<>());
                recent=deck;level=new java.lang.ref.WeakReference<>(m.level);return;
            }
            if(!m.level.getBlockState(b).isAir()||!grid.open(b.above())||!grid.open(b.above(2)))throw new IllegalStateException("桥面被占用或净空不足");
        }
        throw new IllegalStateException("前方 12 格内没有同高对岸");
    }
    private boolean occupied(Minecraft m,BlockPos q){
        return !m.level.getEntities(m.player,new AABB(q).expandTowards(0,2,0).inflate(.09),e->e.isAlive()).isEmpty();
    }
    private void remove(Minecraft m,BlockPos q){
        var p=m.player;
        if(!deck.placed.contains(q)||!q.equals(deck.placed.getLast())||p.getBoundingBox().inflate(.12).intersects(new AABB(q.above()))||
            !p.blockPosition().below().equals(support)||Atlas.forbidden(q)||occupied(m,q))throw new IllegalStateException("桥面有占用或不在自建记录中");
        var state=m.level.getBlockState(q);
        if(dig!=null&&state.isAir()){
            m.gameMode.stopDestroyBlock();dig=null;deck.placed.removeLast();age=0;wait=4;return;
        }
        if(!state.is(Blocks.COBBLESTONE)||!m.level.getBlockState(q.above()).isAir()||!m.level.getBlockState(q.below()).isAir())
            throw new IllegalStateException("桥面或支撑已变化，停止回拆");
        for(var dir:List.of(deck.dir.getClockWise(),deck.dir.getCounterClockWise())){
            var b=q.relative(dir);if(!m.level.getBlockState(b).isAir())throw new IllegalStateException("桥面已接入其他方块，停止回拆");
        }
        var pick=Combat.first(m,PICKS);
        if(pick==null)throw new IllegalStateException("回拆需要可用的镐");
        if(!Combat.equip(m,pick))return;
        if(Vitals.worn(p.getMainHandItem())||ProtectedStacks.locked(p.getMainHandItem()))throw new IllegalStateException("工具已锁定或耐久不足");
        var hit=SurvivalHands.trace(m,q,false);
        if(hit==null)throw new IllegalStateException("目标桥面被遮挡");
        SurvivalHands.face(m,hit);
        if(dig==null){dig=q;m.gameMode.startDestroyBlock(q,hit.getDirection());}
        else m.gameMode.continueDestroyBlock(q,hit.getDirection());
        if(age%5==0)p.swing(InteractionHand.MAIN_HAND);
    }
    public boolean tick(Minecraft m){
        if(deck==null)prepare(m);
        var p=m.player;walk(m,false);crouch(m,true);p.setSprinting(false);
        if(++age>180||!p.onGround()||p.isInWater()||p.isOnFire()||!m.level.getBlockState(support).isCollisionShapeFullBlock(m.level,support))
            throw new IllegalStateException("临时桥支点或站姿已变化");
        if(!p.isShiftKeyDown()||!p.isCrouching()||wait-->0)return false;
        if(dig!=null){remove(m,dig);return false;}
        if(pending!=null){
            if(!m.level.getBlockState(pending).is(Blocks.COBBLESTONE)||Workshop.count(m,"cobblestone")>=initial)return false;
            deck.placed.add(pending);step=pending;pending=null;age=0;
        }
        if(step!=null){
            if(!new Navigator.Terrain(m.level).stand(step.above())||occupied(m,step))throw new IllegalStateException("下一格桥面失效");
            var delta=Vec3.atBottomCenterOf(step.above()).subtract(p.position());
            if(delta.horizontalDistance()>.14){Combat.face(m,delta);walk(m,true);return false;}
            if(p.getDeltaMovement().horizontalDistance()>.035)return false;
            support=step;step=null;age=0;return false;
        }
        if(undo){
            message="回拆自建桥 · 尚余 "+deck.placed.size()+" 格";
            if(deck.placed.isEmpty()){cancel(m);message="已退回原岸并移除自建桥面";return true;}
            var end=deck.placed.getLast();
            if(end.equals(support)){
                var back=support.relative(deck.dir.getOpposite());
                if(!deck.placed.contains(back)&&!deck.from.equals(back))throw new IllegalStateException("桥面记录不连续");
                step=back;
            }else if(support.equals(deck.to))step=end;
            else remove(m,end);
            return false;
        }
        message="搭桥 · 已核实 "+deck.placed.size()+"/"+total+" 格";
        if(support.equals(deck.to)){cancel(m);message="已过桥 · 自建 "+total+" 格";return true;}
        var next=support.relative(deck.dir);
        if(next.equals(deck.to)){step=next;return false;}
        if(!m.level.getBlockState(next).isAir()||Atlas.forbidden(next)||Atlas.forbidden(next.above())||occupied(m,next))
            throw new IllegalStateException("桥面已变化或有实体");
        if(Workshop.usable(m,"cobblestone")<1)throw new IllegalStateException("缺少可用圆石");
        if(!Combat.equip(m,"cobblestone"))return false;
        if(ProtectedStacks.locked(p.getMainHandItem()))throw new IllegalStateException("手持建材已锁定");
        var center=Vec3.atBottomCenterOf(support.above());var f=deck.dir.getUnitVec3();var rel=p.position().subtract(center);
        if(Math.abs(rel.dot(deck.dir.getClockWise().getUnitVec3()))>.30||rel.dot(f)>.82)throw new IllegalStateException("偏离桥面中心");
        if(rel.dot(f)<.57){Combat.face(m,center.add(f.scale(.72)).subtract(p.position()));walk(m,true);return false;}
        if(p.getDeltaMovement().horizontalDistance()>.02)return false;
        var hit=m.level.clip(new ClipContext(p.getEyePosition(),Vec3.atCenterOf(support).relative(deck.dir,.499),ClipContext.Block.OUTLINE,ClipContext.Fluid.NONE,p));
        if(hit.getType()!=HitResult.Type.BLOCK||!support.equals(hit.getBlockPos())||hit.getDirection()!=deck.dir)return false;
        SurvivalHands.face(m,hit);initial=Workshop.count(m,"cobblestone");
        if(!m.gameMode.useItemOn(p,InteractionHand.MAIN_HAND,hit).consumesAction())throw new IllegalStateException("搭桥未获确认");
        pending=next;wait=3;return false;
    }
}
