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
    private String message="";
    static int light(Minecraft m){
        var q=m.player.blockPosition();
        return Math.max(m.level.getBrightness(LightLayer.BLOCK,q),m.level.getEffectiveSkyBrightness(q));
    }
    static boolean dark(int level,boolean sky){return !sky && level<=6;}
    static boolean dark(Minecraft m){
        return m.level.dimension()==Level.OVERWORLD && dark(light(m),m.level.canSeeSky(m.player.blockPosition()));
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
                    if(j.recorder!=null)j.recorder.write(m,j,"torch",Map.of("beforeLight",beforeLight,
                        "blockLight",m.level.getBrightness(LightLayer.BLOCK,pending),"consumed",before-Workshop.count(m,"torch")));
                }
                message="矿道已照亮 · 亮度 "+light(m)+" / 15";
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
        var hit=spot(m,behind);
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
                if(item(stack).equals("torch") && stack.getCustomName()==null){
                    p.getInventory().setSelectedSlot(i);return true;
                }
            }
            equip=Workshop.equipPlain("torch",previous==8?7:9);
            return true;
        }
        if(!item(p.getMainHandItem()).equals("torch")||p.getMainHandItem().getCustomName()!=null){
            cancel(m);cooldown=15;return false;
        }
        beforeLight=light(m);pending=hit.getBlockPos().above();wait=0;before=Workshop.count(m,"torch");
        message="放置火把并核对亮度";
        try { use(m,hit); }
        catch(IllegalStateException rejected){cancel(m);cooldown=15;}
        return true;
    }
}
