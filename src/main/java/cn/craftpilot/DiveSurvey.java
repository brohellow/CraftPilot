package cn.craftpilot;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.*;
import net.minecraft.tags.FluidTags;

/** Shallow, visible treasure only. Do not enter caves or move inventory. */
final class DiveSurvey implements RunStep{
    private BlockPos exit,chest;
    private int age,scan,air,wait;
    private boolean rising,opened,seen;
    private String message="核对呼吸和垂直回程";
    public String status(){return message;}
    public boolean ownsScreen(Minecraft m){return opened&&m.player!=null&&m.player.containerMenu instanceof net.minecraft.world.inventory.ChestMenu;}
    public void cancel(Minecraft m){
        m.options.keyJump.setDown(false);m.options.keyShift.setDown(false);m.options.keyUp.setDown(false);
        if(ownsScreen(m))m.player.closeContainer();
    }
    private boolean wet(Minecraft m,BlockPos q){
        return m.level.isLoaded(q)&&!Atlas.forbidden(q)&&m.level.getBlockState(q).is(Blocks.WATER)&&m.level.getFluidState(q).isSource()&&!m.level.getBlockState(q.below()).is(Blocks.MAGMA_BLOCK);
    }
    public boolean tick(Minecraft m){
        var p=m.player;var here=p.blockPosition();age++;
        if(exit==null){
            if(!p.isInWater()||p.isUnderWater()||p.getAirSupply()<260||Combat.threat(m)||p.getHealth()<14)
                throw new IllegalStateException("请从无威胁的平静水面满氧开始");
            exit=wet(m,here)?here:here.below();
            if(!wet(m,exit)||!m.level.getBlockState(exit.above()).isAir()||!m.level.getBlockState(exit.above(2)).isAir())throw new IllegalStateException("未核实水面换气点");
            air=p.getAirSupply();
        }
        if(age>240||p.isInLava())throw new IllegalStateException("水下行程受阻，请接管");
        if(Combat.threat(m)||p.getAirSupply()<Math.max(145,air/2)||age>=120||Math.abs(p.getX()-exit.getX()-.5)>1.15||Math.abs(p.getZ()-exit.getZ()-.5)>1.15)
            rising=true;
        if(!rising&&chest==null){
            m.options.keyJump.setDown(true);
            for(int i=0;i<32&&scan<5*5*7;i++,scan++){
                var q=exit.offset(scan%5-2,-1-scan/25,scan/5%5-2);
                if(!m.level.isLoaded(q)||Atlas.forbidden(q)||!m.level.getBlockState(q).is(Blocks.CHEST)||!wet(m,q.above()))continue;
                var hit=m.level.clip(new ClipContext(p.getEyePosition(),Vec3.atCenterOf(q),ClipContext.Block.OUTLINE,ClipContext.Fluid.NONE,p));
                if(hit.getType()!=HitResult.Type.BLOCK||!hit.getBlockPos().equals(q))continue;
                boolean clear=true;
                for(int y=exit.getY();y>q.getY();y--)if(!wet(m,new BlockPos(exit.getX(),y,exit.getZ()))){clear=false;break;}
                if(clear){chest=q.immutable();Atlas.mark(m,"水下宝箱",chest,true);Atlas.mark(m,"水面换气点",exit,false);break;}
            }
            if(chest==null&&scan>=175)throw new IllegalStateException("7 格深度内未找到可见且可垂直撤出的宝箱");
            return false;
        }
        if(!rising&&opened){
            if(ownsScreen(m)){
                if(++wait<6)return false;
                var stock=new TreeMap<String,Integer>();
                for(var slot:p.containerMenu.slots)if(slot.container!=p.getInventory()&&slot.hasItem())stock.merge(SurvivalHands.item(slot.getItem()),slot.getItem().getCount(),Integer::sum);
                Atlas.load(m).stock.put("水下宝箱",stock);Atlas.save();seen=true;rising=true;
            }else if(++wait>=18)rising=true;
            else return false;
        }
        if(rising){
            if(ownsScreen(m))p.closeContainer();
            opened=false;m.options.keyShift.setDown(false);m.options.keyJump.setDown(true);message="上浮换气";
            if(p.isUnderWater())return false;
            if(!seen)throw new IllegalStateException("已优先上浮，宝箱没有核实");
            cancel(m);message="已浮出水面 · 宝箱内容已索引，未移动物品";return true;
        }
        if(!wet(m,exit)||!m.level.getBlockState(chest).is(Blocks.CHEST)||!m.level.getBlockState(exit.above()).isAir()){
            rising=true;return false;
        }
        var hit=SurvivalHands.trace(m,chest,false);
        m.options.keyJump.setDown(false);
        if(hit==null){
            if(p.getY()<=chest.getY()+1.25||!wet(m,here.below())){rising=true;return false;}
            m.options.keyShift.setDown(true);message="向可见宝箱下潜 · 剩余氧气 "+p.getAirSupply();return false;
        }
        m.options.keyShift.setDown(false);
        if(p.isShiftKeyDown())return false;
        SurvivalHands.face(m,hit);
        opened=m.gameMode.useItemOn(p,net.minecraft.world.InteractionHand.MAIN_HAND,hit).consumesAction();
        if(!opened)rising=true;else message="只读核对宝箱";return false;
    }
}
