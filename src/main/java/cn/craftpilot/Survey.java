package cn.craftpilot;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.*;

final class Survey implements RunStep {
    static final Map<String,String> names=Map.ofEntries(Map.entry("寻找沙漠","desert"),Map.entry("寻找雪地","snow"),Map.entry("寻找竹林","bamboo"),Map.entry("寻找海洋","ocean"),
        Map.entry("勘察古城","ancient"),Map.entry("勘察试炼密室","trial"),Map.entry("勘察林地府邸","mansion"),Map.entry("勘察废弃矿井","shaft"),Map.entry("勘察末地城","endcity"),
        Map.entry("勘察海底神殿","monument"),Map.entry("登记设备","register"),Map.entry("巡检设备","inspect"),Map.entry("查看远征补给","supplies"),Map.entry("标记废弃矿洞","abandoned"),Map.entry("封闭废弃矿洞","seal"));
    final String op;int scans,age;String message="检查探索条件";BlockPos start,found;RunStep path;boolean returning;
    final Set<BlockPos> visited=new HashSet<>();
    Survey(String op){this.op=op;}
    public String status(){return message;}
    public void cancel(Minecraft m){if(path!=null)path.cancel(m);}
    static String biome(Minecraft m,BlockPos q){return m.level.getBiome(q).unwrapKey().map(k->k.identifier().toString()).orElse("未知群系");}
    boolean matches(String b){return switch(op){
        case "snow"->b.contains("snow")||b.contains("frozen");case "bamboo"->b.endsWith("bamboo_jungle");
        case "ocean"->b.endsWith("ocean");default->b.equals("minecraft:"+op);};}
    boolean structure(String b){return switch(op){
        case "ancient"->b.endsWith(":reinforced_deepslate");case "trial"->b.endsWith(":trial_spawner")||b.endsWith(":vault");
        case "mansion"->b.endsWith(":dark_oak_planks");case "shaft"->b.endsWith(":rail")||b.endsWith(":cobweb");
        case "endcity"->b.endsWith(":purpur_block")||b.endsWith(":end_rod");case "monument"->b.endsWith(":prismarine_bricks");
        default->false;};}
    static Map<String,Integer> needs(Minecraft m){
        var out=new TreeMap<String,Integer>();
        for(var e:Map.of("torch",16,"shield",1,"water_bucket",1,"arrow",32,"bow",1,"cobblestone",48,"golden_apple",2).entrySet())
            if(Workshop.count(m,e.getKey())<e.getValue())out.put(e.getKey(),e.getValue()-Workshop.count(m,e.getKey()));
        if(Combat.foodCount(m)<8)out.put("food",8-Combat.foodCount(m));return out;
    }
    public boolean tick(Minecraft m){
        var p=m.player;var here=p.blockPosition();
        if(++age>12000||Combat.threat(m)||p.getHealth()<10)throw new IllegalStateException("请先确保安全再探索");
        if(start==null)start=here.immutable();
        if(op.equals("supplies")){
            var gap=needs(m);message=gap.isEmpty()?"基础远征用品已齐":"缺口 "+gap;
            Journal.save(Journal.project(Journal.world(m)).resolve("expedition.json"),Map.of("missing",gap,"status",Vitals.snapshot(m),"exit",start.toShortString()));return true;
        }
        if(op.equals("register")||op.equals("abandoned")){
            if(!(m.hitResult instanceof BlockHitResult h)||h.getType()!=HitResult.Type.BLOCK)throw new IllegalStateException("请对准目标");
            var q=h.getBlockPos();
            if(op.equals("abandoned")){
                var pos=q.relative(h.getDirection());if(!m.level.getBlockState(pos).isAir()||pos.equals(here)||pos.equals(here.above()))throw new IllegalStateException("请标记闲置的空洞");
                Atlas.mark(m,"待封口",pos,false);message="已标记一格封口位置";return true;
            }
            if(!m.level.getBlockState(q).hasBlockEntity()&&!m.level.getBlockState(q).isSignalSource())throw new IllegalStateException("请对准设备或红石元件");
            Atlas.mark(m,"设备"+q.getX()+"_"+q.getY()+"_"+q.getZ(),q,true);message="已登记设备";return true;
        }
        if(op.equals("seal")){
            var q=Atlas.at(m,"待封口");
            if(scans>0){
                if(m.level.getBlockState(q).is(Blocks.COBBLESTONE)){Atlas.forget(m,"待封口");message="已封闭标记位置";return true;}
                if(++scans>30)throw new IllegalStateException("封口未确认");return false;
            }
            if(!m.level.getBlockState(q).isAir()||q.distSqr(here)<4||!m.level.getEntities(p,new AABB(q).inflate(.4),e->e.isAlive()).isEmpty()||Atlas.forbidden(q))throw new IllegalStateException("封口处被占用");
            if(Workshop.usable(m,"cobblestone")<1)throw new IllegalStateException("需要圆石");
            if(!Combat.equip(m,"cobblestone"))return false;
            var h=SurvivalBuild.support(m,q);if(h==null)throw new IllegalStateException("没有可见支撑面");
            SurvivalHands.use(m,h);scans=1;return false;
        }
        if(op.equals("inspect")){
            if(age%100!=1)return false;
            var events=new TreeMap<String,Object>();
            Atlas.load(m).places.forEach((key,value)->{
                if(!key.startsWith("设备")||events.size()>=12)return;
                var b=value.pos();if(!m.level.isLoaded(b)||b.distSqr(here)>32*32)return;
                var s=m.level.getBlockState(b);
                events.put(key,Map.of("block",Pilot.block(m,b),"signal",m.level.getBestNeighborSignal(b),"lit",s.hasProperty(BlockStateProperties.LIT)&&s.getValue(BlockStateProperties.LIT),
                    "drops",m.level.getEntitiesOfClass(ItemEntity.class,new AABB(b).inflate(3)).size()));
            });
            if(events.isEmpty())throw new IllegalStateException("附近没有登记的设备");
            if(Pilot.job!=null)Pilot.job.event("inspection",events);message="巡检 "+events.size()+" 台 · 第 "+(++scans)+" 轮";return scans>=4;
        }
        if(!Set.of("desert","snow","bamboo","ocean").contains(op)){
            int offset=scans++;
            for(int i=0;i<512;i++){
                int j=offset*512+i;if(j>=33*33*17)throw new IllegalStateException("未观察到结构特征，未登记目标");
                var q=here.offset(j%33-16,j/1089-8,j/33%33-16);
                if(!m.level.isLoaded(q)||!structure(Pilot.block(m,q)))continue;
                var v=Vec3.atCenterOf(q);
                if(!Combat.clear(m,p.getEyePosition(),v.subtract(v.subtract(p.getEyePosition()).normalize().scale(.85))))continue;
                Atlas.mark(m,"线索"+op,q,true);Atlas.mark(m,"出口"+op,start,false);
                message="找到可见特征方块，尚未确认整座结构";
                if(Pilot.job!=null)Pilot.job.event("structure",Map.of("feature",Pilot.block(m,q),"exit",start.toShortString(),"risk",Vitals.snapshot(m),"missing",needs(m)));
                return true;
            }
            return false;
        }
        if(matches(biome(m,here))&&!returning){Atlas.mark(m,"群系"+op,here,false);message="已到 "+biome(m,here);return true;}
        if(path!=null){
            if(!path.tick(m)){message=path.status();return false;}
            path=null;if(returning)throw new IllegalStateException("探索范围内未找到目标，已返回出发点");
        }
        if(++scans>6||here.distSqr(start)>80*80||p.getFoodData().getFoodLevel()<11){returning=true;path=new Atlas.Travel(start,1);return false;}
        var grid=new Navigator.Terrain(m.level);double score=Double.MAX_VALUE;
        for(int x=-24;x<=24;x+=4)for(int z=-24;z<=24;z+=4){
            var q=here.offset(x,0,z);if(!m.level.isLoaded(q)||q.distSqr(here)<64||q.distSqr(start)>96*96)continue;
            boolean match=matches(biome(m,q));double cost=match?q.distSqr(here):2400-q.distSqr(start)/8;
            if(cost>=score||visited.stream().anyMatch(a->a.distSqr(q)<36))continue;
            for(int dy=5;dy>=-5;dy--)if(grid.stand(q.above(dy))){score=cost;found=q.above(dy);break;}
        }
        if(found==null){returning=true;path=new Atlas.Travel(start,1);}else{
            visited.add(found);path=new Navigator(found,1);if(Pilot.job!=null)Pilot.job.event("exploreOffset",found.subtract(start).toShortString());found=null;
        }
        return false;
    }
}
