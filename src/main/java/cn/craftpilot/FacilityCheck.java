package cn.craftpilot;
import java.util.*;
import java.util.concurrent.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.*;
import net.minecraft.world.Container;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.properties.*;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.entity.item.ItemEntity;
import static cn.craftpilot.SurvivalHands.*;
import static net.minecraft.world.level.block.Blocks.*;

/** Read only the installation the player explicitly selected. Copy values, never inventory references, to the client thread. */
final class FacilityCheck implements RunStep {
    record Unit(int kind,int x,int y,int z,int direction){
        BlockPos point(int dx,int dy,int dz){
            var face=Direction.from2DDataValue(direction);return new BlockPos(x,y,z).relative(face.getClockWise(),dx).relative(face,dz).above(dy);
        }
    }
    record Line(String port,int items,int empty,int slots,boolean lit,String issue){}
    private final Unit unit;
    private int tick,sample;
    private volatile boolean stopped;
    private CompletableFuture<List<Line>> task;
    private List<Line> first;
    private String status="采集设备运行状态";
    private final String world;
    static java.nio.file.Path path(String world){return Journal.project(world).resolve("facility.json");}
    static Unit last(Minecraft m){
        try{
            var file=path(Journal.world(m));if(!java.nio.file.Files.isRegularFile(file))return null;
            var u=Journal.JSON.fromJson(java.nio.file.Files.readString(file),Unit.class);
            if(u.kind>=0&&u.kind<Machines.NAMES.length&&u.direction>=0&&u.direction<4)return u;
        }catch(Exception ignored){}
        return null;
    }
    FacilityCheck(Minecraft m,Unit u){world=Journal.world(m);unit=u;}
    public String status(){return status;}
    public void cancel(Minecraft m){stopped=true;if(task!=null)task.cancel(false);}
    private static void port(net.minecraft.server.level.ServerLevel w,BlockPos q,Block block,String label,List<Line> lines){
        if(!w.isLoaded(q)||!w.getBlockState(q).is(block)||!(w.getBlockEntity(q) instanceof Container c)){
            lines.add(new Line(label,0,0,0,false,"元件已变更或未加载"));return;
        }
        int total=0,empty=0;boolean full=true;
        for(int i=0;i<c.getContainerSize();i++){
            var stack=c.getItem(i);if(stack.isEmpty()){empty++;full=false;continue;}
            total+=stack.getCount();if(stack.getCount()<Math.min(stack.getMaxStackSize(),c.getMaxStackSize()))full=false;
        }
        var state=w.getBlockState(q);boolean lit=state.hasProperty(BlockStateProperties.LIT)&&state.getValue(BlockStateProperties.LIT);
        String issue=full?"已满":total==0&&(label.contains("进料")||label.contains("燃料"))?"待补给":"";
        if(block==FURNACE){
            if(!c.getItem(2).isEmpty()&&c.getItem(2).getCount()>=c.getItem(2).getMaxStackSize())issue="成品堵塞";
            else if(!lit&&c.getItem(0).isEmpty())issue="缺原料";
            else if(!lit&&c.getItem(1).isEmpty())issue="缺燃料";
            else if(!lit)issue="未点燃，检查配方和燃料";
        }
        if(block==HOPPER&&state.hasProperty(HopperBlock.ENABLED)&&!state.getValue(HopperBlock.ENABLED)&&!label.contains("过滤"))issue="红石锁定";
        if(block==HOPPER&&label.contains("过滤")){
            var target=c.getItem(0);boolean ok=target.getMaxStackSize()==64&&target.getCount()>=41;
            for(int i=1;i<5;i++)ok&=c.getItem(i).getCount()==1&&c.getItem(i).getMaxStackSize()==64&&!net.minecraft.world.item.ItemStack.isSameItemSameComponents(c.getItem(i),target);
            if(!ok)issue="核对过滤料和四格占位品";
        }
        lines.add(new Line(label,total,empty,c.getContainerSize(),lit,issue));
    }
    private List<Line> scan(net.minecraft.server.level.ServerLevel w){
        var out=new ArrayList<Line>();
        switch(unit.kind){
            case 3->{port(w,unit.point(0,2,0),BARREL,"进料",out);port(w,unit.point(0,1,0),HOPPER,"传送",out);port(w,unit.point(0,0,0),BARREL,"出料",out);}
            case 4->{for(int x:new int[]{-2,1}){
                String k=x<0?"左":"右";
                port(w,unit.point(x,4,0),BARREL,k+"进料",out);port(w,unit.point(x+1,3,0),BARREL,k+"燃料",out);
                port(w,unit.point(x,3,0),HOPPER,k+"进料漏斗",out);
                port(w,unit.point(x+1,2,0),HOPPER,k+"燃料漏斗",out);
                port(w,unit.point(x,1,0),HOPPER,k+"输出漏斗",out);
                port(w,unit.point(x,2,0),FURNACE,k+"炉",out);port(w,unit.point(x,0,0),BARREL,k+"出料",out);
            }}
            case 5,8->{port(w,unit.point(0,0,0),BARREL,"出料",out);port(w,unit.point(0,1,0),HOPPER,"收集",out);}
            case 9->{port(w,unit.point(0,5,0),BARREL,"进料",out);port(w,unit.point(0,3,0),HOPPER,"过滤",out);port(w,unit.point(0,1,0),BARREL,"命中出料",out);port(w,unit.point(-1,4,0),BARREL,"旁路出料",out);}
            case 10->{for(int x=0;x<=1;x++)port(w,unit.point(x,0,0),BARREL,"收集桶"+(x+1),out);}
            default->{}
        }
        int drops=w.getEntitiesOfClass(ItemEntity.class,new AABB(unit.point(0,1,0)).inflate(4)).stream().mapToInt(i->i.getItem().getCount()).sum();
        out.add(new Line("周围掉落",drops,0,0,false,drops>16?"检查收集口":""));
        return List.copyOf(out);
    }
    public boolean tick(Minecraft m){
        if(++tick>700||!Sense.solo(m)||m.player.blockPosition().distSqr(unit.point(0,0,0))>32*32||!world.equals(Journal.world(m))||Combat.threat(m))
            throw new IllegalStateException("巡检只在登记设施周围 32 格内进行");
        if(task!=null){
            if(!task.isDone())return false;
            var values=task.join();task=null;if(values.isEmpty())throw new IllegalStateException("设备已变化，检查停止");
            if(first==null)first=values;
            var report=new ArrayList<String>();
            for(int i=0;i<values.size();i++){
                var r=values.get(i);int delta=r.items()-first.get(i).items();
                report.add(r.port()+" "+r.items()+" 件 ("+(delta>0?"+":"")+delta+")"+(r.slots()>0?" 空格 "+r.empty():"")+(r.lit()?" 工作中":"")+" "+r.issue());
            }
            if(unit.kind()==4){
                for(int i:new int[]{6,13}){
                    int count=values.get(i).items()-first.get(i).items();
                    report.add(values.get(i).port()+"净增 "+count+" 件 · 观测 "+(tick-1)+" 刻");
                }
            }
            if(unit.kind()==5){
                var bin=values.get(0);var funnel=values.get(1);
                if(bin.slots()==0||bin.empty()==0||funnel.empty()==0||values.getLast().items()>0)
                    report.addFirst("收集通道有堆积风险，请先清空出料并核对周围掉落");
            }
            if(Pilot.job!=null)Pilot.job.event("facilitySample",report);
            Journal.save(Journal.project(world).resolve("facility-check.json"),report);
            sample++;status="巡检 "+sample+"/5 · "+values.stream().filter(v->!v.issue().isBlank()).map(v->v.port()+" "+v.issue()).findFirst().orElse("可在设施页查看明细");
            return sample>=5;
        }
        if(tick%(unit.kind()==4?110:40)!=1)return false;
        var server=m.getSingleplayerServer();var dim=m.level.dimension();var id=m.player.getUUID();
        task=server.submit(()->{
            var w=server.getLevel(dim);var p=server.getPlayerList().getPlayer(id);
            if(stopped||w==null||p==null||p.level()!=w||server.isPublished()||p.blockPosition().distSqr(unit.point(0,0,0))>32*32)return List.of();
            return scan(w);
        });return false;
    }
}
