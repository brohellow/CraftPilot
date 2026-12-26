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
    final Set<BlockPos> visited=new HashSet<>(),checkedBells=new HashSet<>();
    final List<String> legs=new ArrayList<>();
    int sample,chunk;double score;BlockPos pivot,bell;
    private Navigator.Terrain terrain;
    private final List<BlockPos> clues=new ArrayList<>();
    private final Set<String> traits=new TreeSet<>();
    private final Map<String,Integer> priorDrops=new TreeMap<>();
    private final Deque<BlockPos> containers=new ArrayDeque<>();
    BlockPos inspecting;int waiting;boolean opened;int full;
    public boolean ownsScreen(Minecraft m){
        if(!opened||m.player==null)return false;
        var menu=m.player.containerMenu;
        return menu instanceof net.minecraft.world.inventory.ChestMenu||menu instanceof net.minecraft.world.inventory.HopperMenu||
            menu instanceof net.minecraft.world.inventory.ShulkerBoxMenu;
    }
    Survey(String op){this.op=op;}
    public String status(){return message;}
    public void cancel(Minecraft m){if(path!=null)path.cancel(m);if(ownsScreen(m))m.player.closeContainer();}
    static String biome(Minecraft m,BlockPos q){return m.level.getBiome(q).unwrapKey().map(k->k.identifier().toString()).orElse("未知群系");}
    boolean matches(String b){return switch(op){
        case "snow"->b.contains("snow")||b.contains("frozen");case "bamboo"->b.endsWith("bamboo_jungle");
        case "ocean"->b.endsWith("ocean");case "village"->false;default->b.equals("minecraft:"+op);};}
    boolean structure(String b){return switch(op){
        case "ancient"->b.endsWith(":reinforced_deepslate")||b.endsWith(":sculk_shrieker")||b.endsWith(":sculk_sensor");case "trial"->b.endsWith(":trial_spawner")||b.endsWith(":vault");
        case "mansion"->b.endsWith(":dark_oak_planks")||b.endsWith(":dark_oak_stairs")||b.endsWith(":red_carpet");case "shaft"->b.endsWith(":rail")||b.endsWith(":cobweb");
        case "endcity"->b.endsWith(":purpur_block")||b.endsWith(":end_rod");case "monument"->b.endsWith(":prismarine_bricks")||b.endsWith(":dark_prismarine")||b.endsWith(":sea_lantern");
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
        if(op.equals("inspect"))return inspect(m);
        if(!Set.of("desert","snow","bamboo","ocean","village").contains(op))return scanStructure(m);
        if(op.equals("village")&&m.level.dimension()!=net.minecraft.world.level.Level.OVERWORLD)throw new IllegalStateException("寻找村庄仅用于主世界");
        if(matches(biome(m,here))&&!returning){
            if(path!=null)path.cancel(m);
            Atlas.mark(m,"群系"+op,here,false);message="已到 "+biome(m,here)+" · "+summary();return true;
        }
        if(path!=null){
            try{if(!path.tick(m)){message=(returning?"按预算返程 · ":"")+path.status();return false;}}
            catch(IllegalStateException ex){
                path.cancel(m);path=null;
                if(returning||m.player.isInWater()||m.player.isOnFire()||!m.player.onGround()||ex.getMessage().contains("控制"))throw ex;
                if(bell!=null)checkedBells.add(bell);
                bell=null;chunk=0;sample=0;pivot=null;scans++;message="路线不通，重选探索方向";return false;
            }
            path.cancel(m);path=null;
            if(returning)throw new IllegalStateException("范围内未确认目标，已回起点 · "+summary());
            if(bell!=null){
                boolean villagers=m.level.getEntitiesOfClass(net.minecraft.world.entity.npc.villager.Villager.class,new AABB(bell).inflate(32),v->v.isAlive()&&p.hasLineOfSight(v)).size()>0;
                if(villagers&&m.level.getBlockState(bell).is(Blocks.BELL)&&here.distSqr(bell)<=16){
                    Atlas.mark(m,"村钟",bell,true);Atlas.mark(m,"村庄",here,false);Atlas.mark(m,"探村起点",start,false);
                    message="已核实村钟和村民 · "+summary();return true;
                }
                checkedBells.add(bell);bell=null;
            }
            chunk=0;pivot=null;sample=0;
        }
        if(scans>=6||here.distSqr(start)>80*80||p.getFoodData().getFoodLevel()<11||age>8500)return home(m);
        if(pivot==null){pivot=here.immutable();score=Double.MAX_VALUE;terrain=new Navigator.Terrain(m.level);found=null;sample=0;}
        if(op.equals("village")&&chunk<81){
            long begin=System.nanoTime(),deadline=Perf.slice();int read=0;
            while(chunk<81&&read++<5){
                var c=m.level.getChunkSource().getChunkNow((pivot.getX()>>4)+chunk%9-4,(pivot.getZ()>>4)+chunk/9-4);chunk++;
                if(c!=null)for(var entry:c.getBlockEntities().entrySet()){
                    var q=entry.getKey();
                    if(!(entry.getValue() instanceof net.minecraft.world.level.block.entity.BellBlockEntity)||q.distSqr(pivot)>64*64||q.distSqr(start)>96*96||
                        Math.abs(q.getY()-pivot.getY())>20||Atlas.forbidden(q)||checkedBells.contains(q))continue;
                    if(bell==null||q.distSqr(pivot)<bell.distSqr(pivot))bell=q.immutable();
                }
                if(Perf.expired(deadline))break;
            }
            Perf.record(m,"village",begin,chunk);message="核对已加载区块 · "+chunk+"/81";
            if(chunk>=81&&bell!=null){path=new Navigator(bell,3);scans++;logLeg(bell);return false;}
            return false;
        }
        long begin=System.nanoTime(),deadline=Perf.slice();
        for(int i=0;i<16&&sample<169;i++){
            int k=sample++;
            var q=pivot.offset((k%13-6)*4,0,(k/13-6)*4);
            if(!m.level.isLoaded(q)||q.distSqr(pivot)<64||q.distSqr(start)>96*96||Atlas.forbidden(q))continue;
            boolean match=matches(biome(m,q));double cost=match?q.distSqr(pivot):2400-q.distSqr(start)/8;
            if(cost>=score||visited.stream().anyMatch(a->a.distSqr(q)<36))continue;
            for(int dy=5;dy>=-5;dy--)if(terrain.stand(q.above(dy))){score=cost;found=q.above(dy);break;}
            if(Perf.expired(deadline))break;
        }
        Perf.record(m,"survey",begin,sample);
        if(sample<169){message="勘察可达方向 · "+sample+"/169";return false;}
        if(found==null)return home(m);
        visited.add(found);path=new Navigator(found,1);scans++;logLeg(found);return false;
    }
    private boolean home(Minecraft m){
        returning=true;path=new Atlas.Travel(start,1);
        if(Pilot.job!=null)Pilot.job.event("surveyReturn",Map.of("legs",legs,"reason","预算或补给"));
        return false;
    }
    private String summary(){return legs.isEmpty()?"就地核查":String.join("、",legs);}
    private void logLeg(BlockPos point){
        var d=point.subtract(pivot);String dir=(d.getZ()>0?"南":d.getZ()<0?"北":"")+(d.getX()>0?"东":d.getX()<0?"西":"");
        legs.add(dir+Math.round(Math.sqrt(d.distSqr(BlockPos.ZERO)))+"格");
        if(Pilot.job!=null)Pilot.job.event("exploreOffset",point.subtract(start).toShortString());
    }
    private Map<String,Integer> kit(Minecraft m){
        var out=needs(m);var kit=switch(op){
            case "ancient"->Map.of("white_wool",32,"snowball",16,"golden_apple",4);
            case "trial"->Map.of("shield",1,"milk_bucket",1,"arrow",64);
            case "monument"->Map.of("milk_bucket",2,"oak_door",1,"golden_carrot",8);
            case "mansion"->Map.of("shield",1,"torch",32,"bow",1);
            case "shaft"->Map.of("torch",48,"milk_bucket",2,"shears",1);
            case "endcity"->Map.of("ender_pearl",8,"cobblestone",96,"water_bucket",1);
            default->Map.<String,Integer>of();
        };
        kit.forEach((id,n)->{int lack=n-Workshop.count(m,id);if(lack>0)out.put(id,lack);});return out;
    }
    private boolean scanStructure(Minecraft m){
        var p=m.player;long begin=System.nanoTime(),deadline=Perf.slice();
        for(int i=0;i<224&&scans<18513;i++){
            int j=scans++;var q=start.offset(j%33-16,j/1089-8,j/33%33-16);
            if((i&15)==15&&Perf.expired(deadline)){scans--;break;}
            if(!m.level.isLoaded(q)||Atlas.forbidden(q)||!structure(Pilot.block(m,q)))continue;
            var v=Vec3.atCenterOf(q);
            if(!Combat.clear(m,p.getEyePosition(),v.subtract(v.subtract(p.getEyePosition()).normalize().scale(.85))))continue;
            traits.add(Pilot.block(m,q));if(clues.size()<24)clues.add(q.immutable());
        }
        Perf.record(m,"structure",begin,scans);message="复核结构线索 "+Math.min(100,scans*100/18513)+"% · "+traits.size()+" 类";
        if(scans<18513)return false;
        var risks=switch(op){
            case "ancient"->"避开潜声尖啸体，勿破坏传感器";
            case "trial"->"记录试炼刷怪笼和安全出口，勿误触";
            case "monument"->"氧气、远古守卫者和挖掘疲劳";
            case "mansion"->"提防卫道士和唤魔者";
            case "shaft"->"提防洞穴蜘蛛和断层";
            default->"提防潜影贝、漂浮和虚空";
        };
        var result=Map.of("observed",traits,"samples",clues.size(),"visited",scans,"exit",start.toShortString(),"risk",risks,
            "state",Vitals.snapshot(m),"missing",kit(m),"stage",clues.isEmpty()?"未观察到":"已勘察，不代表完整确认");
        Journal.save(Journal.project(Journal.world(m)).resolve("survey-"+op+".json"),result);
        if(Pilot.job!=null)Pilot.job.event("structure",result);
        if(clues.isEmpty())throw new IllegalStateException("未观察到结构特征，未登记目标");
        Atlas.mark(m,"线索"+op,clues.getFirst(),true);Atlas.mark(m,"出口"+op,start,false);
        message="已记下 "+traits.size()+" 类线索与出口 · "+risks;return true;
    }
    private boolean inspect(Minecraft m){
        var p=m.player;
        if(opened){
            if(++waiting>26&&!ownsScreen(m)){opened=false;message="设备未打开，未推断容量";return false;}
            if(!ownsScreen(m)||waiting<7)return false;
            int size=0,filled=0;
            for(var slot:p.containerMenu.slots)if(slot.container!=p.getInventory()){
                size++;if(slot.hasItem()&&slot.getItem().getCount()>=slot.getMaxStackSize(slot.getItem()))filled++;
            }
            if(size>0&&filled==size)full++;
            if(Pilot.job!=null)Pilot.job.event("capacity",Map.of("offset",inspecting.subtract(start).toShortString(),"fullSlots",filled,"slots",size));
            p.closeContainer();opened=false;return false;
        }
        if(!containers.isEmpty()){
            var q=containers.removeFirst();var hit=SurvivalHands.trace(m,q,false);
            if(hit!=null&&!Atlas.forbidden(q)&&p.containerMenu==p.inventoryMenu&&p.getMainHandItem().isEmpty()){
                inspecting=q;waiting=0;SurvivalHands.use(m,hit);opened=true;
            }
            return false;
        }
        if(scans>=4){message="完成四轮巡检 · 满箱观测 "+full+" 次";return true;}
        if(age%100!=1)return false;
        var events=new TreeMap<String,Object>();
        for(var e:Atlas.load(m).places.entrySet()){
            String key=e.getKey();if(!key.startsWith("设备"))continue;
            if(events.size()>=12)break;
            var b=e.getValue().pos();if(!m.level.isLoaded(b)||b.distSqr(p.blockPosition())>32*32||Atlas.forbidden(b))continue;
            var state=m.level.getBlockState(b);if(!Pilot.block(m,b).equals(e.getValue().block()))continue;
            int drops=m.level.getEntitiesOfClass(ItemEntity.class,new AABB(b).inflate(3)).size();
            int last=priorDrops.getOrDefault(key,0);priorDrops.put(key,drops);
            boolean container=state.is(Blocks.BARREL)||state.is(Blocks.CHEST)||state.is(Blocks.HOPPER)||state.getBlock() instanceof ShulkerBoxBlock;
            boolean canRead=container&&p.getMainHandItem().isEmpty()&&SurvivalHands.trace(m,b,false)!=null;
            if(canRead)containers.add(b);
            events.put(key,Map.of("block",Pilot.block(m,b),"signal",m.level.getBestNeighborSignal(b),"lit",state.hasProperty(BlockStateProperties.LIT)&&state.getValue(BlockStateProperties.LIT),
                "drops",drops,"dropDelta",drops-last,"capacity",canRead?"待开箱核对":"未读取"));
        }
        if(events.isEmpty())throw new IllegalStateException("附近没有登记的设备");
        if(Pilot.job!=null)Pilot.job.event("inspection",events);
        message="巡检 "+events.size()+" 台 · 第 "+(++scans)+" 轮 · 满箱观测 "+full;return false;
    }
}
