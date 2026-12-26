package cn.craftpilot;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.*;
import net.minecraft.tags.FluidTags;

/** Surface-to-chest vertical dives with bounded air reserve. No cave entry or inventory transfers. */
final class DiveSurvey implements RunStep{
    private BlockPos exit,chest;
    private int age,scan,air,wait,depth;
    private boolean clearExit(Minecraft m,BlockPos q){
        if(!m.level.isLoaded(q)||!m.level.getBlockState(exit.above()).isAir()||!m.level.getBlockState(exit.above(2)).isAir())return false;
        for(int y=Math.min(q.getY(),exit.getY());y<=exit.getY();y++){
            var column=new BlockPos(q.getX(),y,q.getZ());
            if(!wet(m,column))return false;
        }
        return true;
    }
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
            if(!p.getMainHandItem().isEmpty()||!p.getOffhandItem().isEmpty())throw new IllegalStateException("水下只读检查请先清空双手，避免误用物品");
            exit=wet(m,here)?here:here.below();
            if(!wet(m,exit)||!m.level.getBlockState(exit.above()).isAir()||!m.level.getBlockState(exit.above(2)).isAir())throw new IllegalStateException("未核实水面换气点");
            air=p.getAirSupply();
            var breathing=p.getEffect(net.minecraft.world.effect.MobEffects.WATER_BREATHING);
            depth=breathing!=null&&breathing.getDuration()>600?15:7;
        }
        if(age>430||p.isInLava())throw new IllegalStateException("水下行程受阻，请接管");
        int fall=Math.max(0,exit.getY()-here.getY());
        int reserve=Math.max(145,40+fall*16);
        if(Combat.threat(m)||p.getAirSupply()<=reserve||age>=(depth==15?220:120)||Math.abs(p.getX()-exit.getX()-.5)>1.15||Math.abs(p.getZ()-exit.getZ()-.5)>1.15)
            rising=true;
        if(!rising&&chest!=null&&(!clearExit(m,here)||!m.level.isLoaded(chest)||!m.level.getBlockState(chest).is(Blocks.CHEST)||Atlas.forbidden(chest)))rising=true;
        if(!rising&&chest==null){
            m.options.keyJump.setDown(true);
            for(int i=0;i<32&&scan<5*5*depth;i++,scan++){
                var q=exit.offset(scan%5-2,-1-scan/25,scan/5%5-2);
                if(!m.level.isLoaded(q)||Atlas.forbidden(q)||!m.level.getBlockState(q).is(Blocks.CHEST)||!wet(m,q.above()))continue;
                var hit=m.level.clip(new ClipContext(p.getEyePosition(),Vec3.atCenterOf(q),ClipContext.Block.OUTLINE,ClipContext.Fluid.NONE,p));
                if(hit.getType()!=HitResult.Type.BLOCK||!hit.getBlockPos().equals(q))continue;
                boolean clear=true;
                for(int y=exit.getY();y>q.getY();y--)if(!wet(m,new BlockPos(exit.getX(),y,exit.getZ()))){clear=false;break;}
                if(clear){chest=q.immutable();Atlas.mark(m,"水下宝箱",chest,true);Atlas.mark(m,"水面换气点",exit,false);break;}
            }
            if(chest==null&&scan>=25*depth)throw new IllegalStateException(depth+" 格深度内未找到可见且可垂直撤出的宝箱");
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
            opened=false;m.options.keyShift.setDown(false);m.options.keyJump.setDown(true);message="上浮换气 · 剩余氧气 "+p.getAirSupply();
            if(p.isUnderWater()&&!clearExit(m,here)&&clearExit(m,new BlockPos(exit.getX(),here.getY(),exit.getZ()))){
                var offset=Vec3.atCenterOf(exit).subtract(p.position());
                p.setYRot((float)Math.toDegrees(Math.atan2(-offset.x,offset.z)));p.setXRot(-40);
                m.options.keyUp.setDown(true);
            }else m.options.keyUp.setDown(false);
            if(p.isUnderWater())return false;
            if(p.getAirSupply()<Math.min(260,air-5)){message="已出水，等待氧气恢复";return false;}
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
        if(!p.getMainHandItem().isEmpty()||!p.getOffhandItem().isEmpty()){rising=true;message="为避免误用物品，请空手再下潜";return false;}
        SurvivalHands.face(m,hit);
        opened=m.gameMode.useItemOn(p,net.minecraft.world.InteractionHand.MAIN_HAND,hit).consumesAction();
        if(!opened)rising=true;else message="只读核对宝箱";return false;
    }
}
