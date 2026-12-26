package cn.craftpilot;

import net.minecraft.client.Minecraft;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import static cn.craftpilot.SurvivalHands.*;

/** Called between mining strokes, never while navigating or holding another interaction. */
final class MineLight {
    private Workshop equip;
    private int previous=-1,cooldown,wait,before,beforeLight;
    private BlockPos pending,last;
    private boolean returning,branch,right;
    void returning(boolean b){returning=b;}
    private static boolean fork(Minecraft m,BlockPos here){
        int ways=0;
        for(var dir:Direction.Plane.HORIZONTAL){
            var v=here.relative(dir);
            if(m.level.isLoaded(v)&&m.level.getBlockState(v).isAir()&&m.level.getBlockState(v.above()).isAir()
                &&m.level.getBlockState(v.below()).isFaceSturdy(m.level,v.below(),Direction.UP))ways++;
        }
        return ways>=3;
    }
    private String message="";
    static int light(Minecraft m){
        var q=m.player.blockPosition();
        return Math.max(m.level.getBrightness(LightLayer.BLOCK,q),m.level.getEffectiveSkyBrightness(q));
    }
    static boolean dark(int level,boolean sky){return !sky && level<=6;}
    static boolean dark(Minecraft m){
        if(m.level.dimension()!=Level.OVERWORLD)return false;
        var here=m.player.blockPosition();
        if(dark(light(m),m.level.canSeeSky(here)))return true;
        if(light(m)>9)return false;
        for(int i=1;i<=3;i++){
            var q=here.relative(m.player.getDirection(),i);
            if(!m.level.isLoaded(q)||!m.level.getBlockState(q).getCollisionShape(m.level,q).isEmpty())break;
            if(!m.level.canSeeSky(q)&&Math.max(m.level.getBrightness(LightLayer.BLOCK,q),m.level.getEffectiveSkyBrightness(q))<=4)return true;
        }
        return false;
    }
    String status(){return message;}
    void cancel(Minecraft m){
        if(equip!=null)equip.cancel(m);
        if(previous>=0&&m.player!=null)m.player.getInventory().setSelectedSlot(previous);
        previous=-1;equip=null;pending=null;
    }
    private BlockHitResult spot(Minecraft m,BlockPos q){
        if(q==null||!m.level.isLoaded(q)||!m.level.getWorldBorder().isWithinBounds(q)
                ||!m.level.getBlockState(q).isAir())return null;
        var floor=q.below();var state=m.level.getBlockState(floor);
        if(state.hasBlockEntity()||!state.getFluidState().isEmpty()||!state.isFaceSturdy(m.level,floor,Direction.UP)
            || !Blocks.TORCH.defaultBlockState().canSurvive(m.level,q))return null;
        return trace(m,floor,true);
    }
    boolean placed(){return last!=null;}
    boolean tick(Minecraft m,BlockPos behind){return tick(m,behind,false);}
    boolean tick(Minecraft m,BlockPos behind,boolean explicit){
        if(cooldown>0){cooldown--;return false;}
        if(pending!=null){
            if(++wait>=4 && m.level.getBlockState(pending).is(Blocks.TORCH)
                && Workshop.count(m,"torch")<before && m.level.getBrightness(LightLayer.BLOCK,pending)>=10){
                last=pending;
                if(Pilot.run!=null){
                    var j=Pilot.run.j;j.torchesPlaced++;
                    if(j.recorder!=null)j.recorder.write(m,j,"torch",Map.of("beforeLight",beforeLight,"block",Pilot.block(m,pending),"position",pending.toShortString(),
                        "blockLight",m.level.getBrightness(LightLayer.BLOCK,pending),"consumed",before-Workshop.count(m,"torch")));
                }
                if(branch&&Sense.solo(m))Atlas.mark(m,"岔路_"+pending.getX()+"_"+pending.getY()+"_"+pending.getZ(),pending,true);
                message=(branch?"已标记岔路":right?(returning?"返程左侧火把":"去程右侧火把"):"矿道已照亮")+" · 亮度 "+light(m)+" / 15";
                cancel(m);cooldown=6;return true;
            }
            if(wait<25)return true;
            cancel(m);cooldown=24;return false;
        }
        var p=m.player;var here=p.blockPosition();
        if(!explicit&&!dark(m)||p.isShiftKeyDown()||p.isUsingItem()||Workshop.usable(m,"torch")==0
            || last!=null && here.distSqr(last)<9 && m.level.getBlockState(last).is(Blocks.TORCH)){
            if(previous>=0)cancel(m);
            return false;
        }
        if(equip!=null){
            if(equip.tick(m))equip=null;
            return true;
        }
        var facing=p.getDirection();
        if(behind!=null&&!behind.equals(here)){
            int dx=here.getX()-behind.getX(),dz=here.getZ()-behind.getZ();
            if(dx!=0||dz!=0)facing=Math.abs(dx)>Math.abs(dz)?(dx>0?Direction.EAST:Direction.WEST):(dz>0?Direction.SOUTH:Direction.NORTH);
        }
        var hit=Control.cfg.side?spot(m,here.relative(returning?facing.getCounterClockWise():facing.getClockWise())):null;
        right=hit!=null;branch=!explicit&&Control.cfg.side&&fork(m,here);
        if(hit==null)hit=spot(m,behind);
        if(hit==null)hit=spot(m,here);
        if(hit==null){
            for(var dir:Direction.Plane.HORIZONTAL){
                hit=spot(m,here.relative(dir));
                if(hit!=null)break;
            }
        }
        if(hit==null){cancel(m);cooldown=6;return false;}
        if(previous<0){
            previous=p.getInventory().getSelectedSlot();
            message="矿道亮度 "+light(m)+" / 15 · 取出火把";
            for(int i=0;i<9;i++){
                var stack=p.getInventory().getItem(i);
                if(item(stack).equals("torch") && stack.getCustomName()==null&&!ProtectedStacks.locked(stack)){
                    p.getInventory().setSelectedSlot(i);return true;
                }
            }
            int slot=-1;
            for(int i=8;i>=0;i--)if(i!=previous&&!Control.cfg.protectedSlots.contains(i)&&!ProtectedStacks.locked(p.getInventory().getItem(i))){slot=i;break;}
            if(slot<0)throw new IllegalStateException("没有可放置火把的未锁定快捷栏");
            equip=Workshop.equipPlain("torch",slot+1);
            return true;
        }
        if(ProtectedStacks.locked(p.getMainHandItem())||!item(p.getMainHandItem()).equals("torch")||p.getMainHandItem().getCustomName()!=null){
            cancel(m);cooldown=15;return false;
        }
        pending=hit.getBlockPos().above();beforeLight=m.level.getBrightness(LightLayer.BLOCK,pending);wait=0;before=Workshop.count(m,"torch");
        message="放置火把并核对亮度";
        try { use(m,hit); }
        catch(IllegalStateException rejected){cancel(m);cooldown=15;}
        return true;
    }
}
