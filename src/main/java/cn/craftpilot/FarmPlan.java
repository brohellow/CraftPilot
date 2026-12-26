package cn.craftpilot;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.*;

/** Read-only survey. A 9x9 crop plot plus a one-block access ring. */
final class FarmPlan implements RunStep{
    BlockPos center;int i;
    Direction gate;
    final Map<String,List<String>> zones=new TreeMap<>();
    String message="对准中心水源或计划水源位置";
    public String status(){return message;}
    void add(String kind,BlockPos q){zones.computeIfAbsent(kind,k->new ArrayList<>()).add(q.toShortString());}
    int count(String k){return zones.getOrDefault(k,List.of()).size();}
    public boolean tick(Minecraft m){
        if(center==null){
            if(!(m.hitResult instanceof BlockHitResult h)||h.getType()!=HitResult.Type.BLOCK)throw new IllegalStateException("请对准拟建水源的泥土或现有水源底部");
            center=h.getBlockPos().immutable();if(m.level.getBlockState(center.above()).is(Blocks.WATER))center=center.above();
            gate=m.player.getDirection().getOpposite();
        }
        long until=Perf.slice();
        while(i<121){
            int x=i%11-5,z=i/11-5;i++;
            var q=center.offset(x,0,z);var state=m.level.getBlockState(q);
            if(!m.level.isLoaded(q)||Atlas.forbidden(q)||!m.level.getWorldBorder().isWithinBounds(q)||state.hasBlockEntity()){add("protected",q);continue;}
            boolean path=Math.abs(x)==5||Math.abs(z)==5||x==gate.getStepX()*Math.abs(x)&&z==gate.getStepZ()*Math.abs(z)&&x*gate.getStepX()+z*gate.getStepZ()>0;
            if(path){
                add("access",q);
                if(!state.isCollisionShapeFullBlock(m.level,q)||!m.level.getBlockState(q.above()).isAir()||!m.level.getBlockState(q.above(2)).isAir())add("blocked",q);
                if(m.level.getBrightness(net.minecraft.world.level.LightLayer.BLOCK,q.above())<9&&(x%4==0||z%4==0))add("light",q.above());
            }else if(x==0&&z==0){
                if(state.is(Blocks.WATER)&&state.getFluidState().isSource())add("water",q);
                else if(state.is(Blocks.DIRT)||state.is(Blocks.GRASS_BLOCK))add("proposedWater",q);
                else add("protected",q);
            }else if(state.is(Blocks.FARMLAND))add("existing",q);
            else if((state.is(Blocks.DIRT)||state.is(Blocks.GRASS_BLOCK))&&m.level.getBlockState(q.above()).isAir())add("till",q);
            else add("protected",q);
            if(Perf.expired(until))break;
        }
        if(i<121)return false;
        Journal.save(Journal.project(Journal.world(m)).resolve("farm-plan.json"),Map.of("center",center.toShortString(),"entry",gate.getName(),"zones",zones));
        message="可耕 "+count("till")+" · 水源 "+count("water")+" · 补光点 "+count("light")+" · 通道受阻 "+count("blocked")+" · 保护 "+count("protected");
        if(Pilot.job!=null)Pilot.job.event("farmPlan",zones);
        return true;
    }
}
