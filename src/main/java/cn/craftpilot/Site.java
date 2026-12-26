package cn.craftpilot;

import net.minecraft.client.Minecraft;
import net.minecraft.core.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.AABB;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Approved creative-only, local construction. Work is queued on the integrated server, never on a remote world. */
final class Site {
    record Blueprint(String world,String id,String request,String raw,int x,int y,int z,int direction,boolean mirror){}
    record Checkpoint(int checked,int total,boolean complete,String reason){}
    record Piece(BlockPos pos,Block block,String stage,Direction.Axis axis){
        net.minecraft.world.level.block.state.BlockState expected(){
            var s=block.defaultBlockState();
            return axis==null?s:s.setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.AXIS,axis);
        }
        boolean matches(net.minecraft.world.level.block.state.BlockState s){
            return s.is(block)&&(axis==null||s==expected());
        }
    }
    static Site latest;
    final Blueprint data;
    final Design design;
    final String world;
    final List<Piece> pieces=new ArrayList<>();
    final Map<String,Integer> amounts=new TreeMap<>();
    final int minX,maxX,minZ,maxZ,height;
    final Direction face;
    final BlockPos origin;
    private volatile boolean cancelled;
    private final Set<Integer> placed=java.util.concurrent.ConcurrentHashMap.newKeySet();
    private SurvivalBuild survival;
    private boolean undo;
    private int removed;
    private int scan;
    final Map<String,Integer> remaining=new TreeMap<>();
    final Map<String,BlockPos> firstMissing=new TreeMap<>();
    final Set<BlockPos> planned=new HashSet<>();
    final Set<BlockPos> temporary=new LinkedHashSet<>();
    private final BitSet incomplete=new BitSet();
    private BlockPos fenceCenter;private int fenceRadius;
    private List<BlockPos> forbiddenCenters=List.of(),danger=List.of();
    boolean useStairs;
    boolean mining(){return survival!=null&&survival.mining();}
    boolean ownsScreen(Minecraft m){return false;}
    boolean surveyed(){return scan==pieces.size();}
    private void protection(Minecraft m){
        var a=Atlas.load(m);
        fenceCenter=a.origin==null?null:a.origin.pos();fenceRadius=a.radius==null?0:a.radius;
        forbiddenCenters=a.places.entrySet().stream().filter(e->e.getKey().startsWith("禁区")).map(e->e.getValue().pos()).toList();
        danger=a.places.entrySet().stream().filter(e->e.getKey().startsWith("危险")).map(e->e.getValue().pos()).toList();
    }
    private boolean protectedArea(BlockPos p){
        if(fenceCenter!=null&&fenceRadius>0){
            long dx=(long)p.getX()-fenceCenter.getX(),dz=(long)p.getZ()-fenceCenter.getZ();
            if(dx*dx+dz*dz>(long)fenceRadius*fenceRadius)return true;
        }
        for(var center:forbiddenCenters)if(p.distSqr(center)<=16)return true;
        return danger.contains(p);
    }
    Map<String,Integer> shortage(Minecraft m){
        var needs=new TreeMap<String,Integer>();
        remaining.forEach((id,n)->{int delta=n-Workshop.usable(m,id);if(delta>0)needs.put(id,delta);});
        return needs;
    }
    String materialSummary(Minecraft m){
        var needs=shortage(m);
        if(needs.isEmpty())return "全部备齐";
        var first=needs.keySet().iterator().next();
        return "缺 "+needs.size()+" 种 · "+first+" ×"+needs.get(first)+" · "+firstMissing.get(first).toShortString();
    }
    boolean unfinished(int index){return incomplete.get(index);}
    void saveShortage(Minecraft m){
        var lines=new ArrayList<Object>();
        firstMissing.clear();
        var layers=new TreeMap<Integer,Integer>();
        for(int i=incomplete.nextSetBit(0);i>=0;i=incomplete.nextSetBit(i+1)){
            var piece=pieces.get(i);
            firstMissing.putIfAbsent(BuiltInRegistries.BLOCK.getKey(piece.block()).getPath(),piece.pos());
            layers.merge(piece.pos().getY(),1,Integer::sum);
        }
        remaining.forEach((id,n)->lines.add(Map.of("block",id,"needed",n,"available",Workshop.usable(m,id),"first",firstMissing.get(id).toShortString())));
        Journal.save(dir().resolve("requirements.json"),Map.of("unbuilt",incomplete.cardinality(),"remainingByY",layers,"bill",lines,"firstConflict",conflict==null?"":conflict.toShortString()));
    }
    private int obstacles,unloaded,unsupported;
    private BlockPos conflict;
    void survey(Minecraft m){
        for(int i=0;i<320&&scan<pieces.size();i++){
            var piece=pieces.get(scan++);var q=piece.pos();
            if(!m.level.isInWorldBounds(q)||!m.level.getWorldBorder().isWithinBounds(q)||!m.level.isLoaded(q)){unloaded++;continue;}
            var state=m.level.getBlockState(q);
            if(piece.matches(state))continue;
            var id=BuiltInRegistries.BLOCK.getKey(piece.block()).getPath();
            incomplete.set(scan-1);remaining.merge(id,1,Integer::sum);firstMissing.putIfAbsent(id,q);
            if(!state.isAir()||state.hasBlockEntity()||Atlas.forbidden(q)){obstacles++;if(conflict==null)conflict=q;}
            if(q.getY()==origin.getY()&&!m.level.getBlockState(q.below()).isFaceSturdy(m.level,q.below(),Direction.UP))unsupported++;
        }
    }
    String surveyLine(){return scan<pieces.size()?"勘察 "+scan+"/"+pieces.size():"冲突 "+obstacles+" · 地面缺支撑 "+unsupported+" · 未加载 "+unloaded+(conflict!=null?" · "+conflict.toShortString():"");}
    boolean clear(){return scan==pieces.size()&&obstacles+unloaded+unsupported==0;}
    void resetSurvey(){scan=obstacles=unloaded=unsupported=0;conflict=null;incomplete.clear();remaining.clear();firstMissing.clear();}
    boolean hasPlaced(){return !placed.isEmpty();}
    void change(Minecraft m,boolean rotate){
        if(checked>0||complete||hasPlaced())throw new IllegalStateException("已有施工记录，请另建项目");
        Direction next=rotate?face.getClockWise():face;
        boolean mirror=rotate?data.mirror:!data.mirror;
        var info=new Blueprint(world,UUID.randomUUID().toString(),data.request,data.raw,origin.getX(),origin.getY(),origin.getZ(),next.get2DDataValue(),mirror);
        latest=new Site(info,design);latest.publish();
    }
    void publish(){
        Journal.save(dir().resolve("blueprint.json"),data);
        Journal.save(dir().resolve("materials.json"),amounts);
        Journal.save(Journal.project(world).resolve("latest.json"),Map.of("id",data.id));checkpoint("等待预览");
    }
    void undo(Minecraft m){
        if(!m.player.isCreative()||placed.isEmpty()||!Sense.solo(m)||!world.equals(Journal.world(m)))throw new IllegalStateException("仅可撤销本项目在创造模式放置的方块");
        protection(m);undo=true;complete=false;generation++;cancelled=false;cursor=removed=0;phase=3;batch=null;survival=null;
    }
    private CompletableFuture<Integer> batch;
    private int cursor,phase;
    boolean complete;
    int checked;
    private volatile int generation;
    Site(Blueprint info,Design d){
        data=info;world=info.world;design=d;
        face=Direction.from2DDataValue(info.direction);
        origin=new BlockPos(info.x,info.y,info.z);
        minX=d.cells().stream().mapToInt(Design.Cell::x).min().orElseThrow();
        maxX=d.cells().stream().mapToInt(Design.Cell::x).max().orElseThrow();
        minZ=d.cells().stream().mapToInt(Design.Cell::z).min().orElseThrow();
        maxZ=d.cells().stream().mapToInt(Design.Cell::z).max().orElseThrow();
        height=1+d.cells().stream().mapToInt(Design.Cell::y).max().orElseThrow();
        for(var c:d.cells()){
            if(!Design.allowed(c.block()))throw new IllegalArgumentException("无效建材");
            var block=BuiltInRegistries.BLOCK.getOptional(Identifier.parse("minecraft:"+c.block())).orElseThrow();
            Direction.Axis axis=null;
            if(c.stage().startsWith("导入结构·")&&block.defaultBlockState().hasProperty(net.minecraft.world.level.block.state.properties.BlockStateProperties.AXIS)){
                axis=switch(c.stage().charAt(c.stage().length()-1)){
                    case 'x'->face.getClockWise().getAxis(); case 'z'->face.getAxis();default->Direction.Axis.Y;};
            }
            pieces.add(new Piece(at(info.mirror?-c.x():c.x(),c.y(),c.z()-minZ),block,c.stage(),axis));
            planned.add(pieces.getLast().pos());amounts.merge(c.block(),1,Integer::sum);
        }
    }
    BlockPos at(int x,int y,int z){return origin.relative(face.getClockWise(),x).above(y).relative(face,z);}
    static void preview(Minecraft m,String goal,String raw,Design d){
        preview(m,goal,raw,d,m.player.blockPosition(),m.player.getDirection());
    }
    static void preview(Minecraft m,String goal,String raw,Design d,BlockPos base,Direction facing){
        var loc=base.relative(facing,4);
        String world=Journal.world(m),id=UUID.randomUUID().toString();
        Site s=new Site(new Blueprint(world,id,goal,raw,loc.getX(),loc.getY(),loc.getZ(),facing.get2DDataValue(),false),d);
        latest=s;
        Journal.save(s.dir().resolve("blueprint.json"),s.data);
        Journal.save(s.dir().resolve("materials.json"),s.amounts);
        Journal.save(Journal.project(world).resolve("latest.json"),Map.of("id",id));
        s.checkpoint("等待预览");
    }
    static Site previous(Minecraft m,Site current){
        Journal.flush();
        String world=Journal.world(m);
        var base=Journal.project(world);
        try(var children=Files.list(base)){
            var folders=children.filter(p->Files.isRegularFile(p.resolve("blueprint.json")))
                .sorted(Comparator.comparingLong(p->p.resolve("blueprint.json").toFile().lastModified())).toList();
            int i=folders.indexOf(current.dir());
            if(i<0||folders.size()<2)return current;
            for(int step=1;step<folders.size();step++){
                Path folder=folders.get(Math.floorMod(i-step,folders.size()));
                try{
                    Site found=read(world,folder);
                    latest=found;Journal.save(base.resolve("latest.json"),Map.of("id",found.data.id));
                    return found;
                }catch(Exception ignored){}
            }
        }catch(Exception ignored){}
        return current;
    }
    private static Site read(String world,Path dir)throws Exception{
        String id=UUID.fromString(dir.getFileName().toString()).toString();
        Blueprint stored=Journal.JSON.fromJson(Files.readString(dir.resolve("blueprint.json")),Blueprint.class);
        if(!world.equals(stored.world)||!id.equals(stored.id))throw new IllegalArgumentException();
        if(stored.raw==null||stored.raw.length()>2_000_000)throw new IllegalArgumentException("蓝图过大");
        Site s=new Site(stored,stored.raw.startsWith("{\"cells\":")?BlueprintImport.readCells(com.google.gson.JsonParser.parseString(stored.raw).getAsJsonObject()):Design.parse(stored.raw));
        if(Files.isRegularFile(dir.resolve("progress.json"))){
            var c=Journal.JSON.fromJson(Files.readString(dir.resolve("progress.json")),Checkpoint.class);
            s.checked=c.checked;s.complete=c.complete;
        }
        var record=dir.resolve("placed.json");
        if(Files.isRegularFile(record))for(int i:Journal.JSON.fromJson(Files.readString(record),int[].class))if(i>=0&&i<s.pieces.size())s.placed.add(i);
        return s;
    }
    static Site load(Minecraft m){
        String world=Journal.world(m);
        if(latest!=null && latest.world.equals(world))return latest;
        latest=null;
        try{
            var base=Journal.project(world);
            var index=base.resolve("latest.json");
            if(!Files.isRegularFile(index))return null;
            String id=UUID.fromString(com.google.gson.JsonParser.parseString(Files.readString(index)).getAsJsonObject().get("id").getAsString()).toString();
            var dir=base.resolve(id);
            latest=read(world,dir);
        }catch(Exception e){throw new IllegalStateException("蓝图文件不可读或与本世界不匹配");}
        return latest;
    }
    private Path dir(){return Journal.project(world).resolve(data.id);}
    private void checkpoint(String why){
        Journal.save(dir().resolve("placed.json"),placed.toArray());
        Journal.save(dir().resolve("progress.json"),new Checkpoint(checked,pieces.size(),complete,why));
    }
    void pause(String why){
        cancelled=true;generation++;
        if(survival!=null)survival.cancel(Minecraft.getInstance());
        if(!complete)checkpoint(why);
    }
    void begin(Minecraft m){
        if(!Sense.solo(m))throw new IllegalStateException("施工仅支持单人世界");
        protection(m);undo=false;
        if(!Journal.world(m).equals(world) || m.player.blockPosition().distSqr(origin)>80*80)throw new IllegalStateException("请回到原施工地点附近");
        if(complete&&(!surveyed()||remaining.isEmpty()))throw new IllegalStateException("该项目已经完工");
        complete=false;survival=m.player.isCreative()?null:new SurvivalBuild(this);
        cancelled=false;generation++;batch=null;cursor=phase=0;
        checkpoint("检查场地");
    }
    String dimensions(){return (maxX-minX+1)+" × "+(maxZ-minZ+1)+" × "+height;}
    String progress(){
        if(survival!=null)return survival.status();
        if(undo)return "撤销中 "+removed+" 块";
        return switch(phase){
            case 0 -> "场地检查 "+cursor+"/"+pieces.size();
            case 1 -> pieces.get(Math.min(cursor,pieces.size()-1)).stage()+" "+cursor+"/"+pieces.size();
            default -> "完工复核 "+cursor+"/"+pieces.size();
        };
    }
    private static void fail(String why,BlockPos q){throw new IllegalStateException(why+"  "+q.toShortString());}
    private int apply(ServerLevel level,int mode,int start,int end,int stamp,UUID user){
        var server=level.getServer();
        var player=server.getPlayerList().getPlayer(user);
        if(cancelled||stamp!=generation||server.isPublished()||player==null||!player.isCreative()||player.level()!=level)
            throw new IllegalStateException("环境变化，施工已暂停");
        var ledger=ConstructionLedger.of(level);
        for(int i=start;i<end;i++){
            if(cancelled||stamp!=generation)return i;
            int idx=mode==3?pieces.size()-1-i:i;
            var piece=pieces.get(idx);
            var q=piece.pos();
            if(!level.isInWorldBounds(q)||!level.getWorldBorder().isWithinBounds(q)||!level.isLoaded(q))fail("超出已加载范围",q);
            var state=level.getBlockState(q);
            if(mode==3){
                if(!placed.contains(idx)||protectedArea(q)||state.hasBlockEntity()||!state.equals(piece.expected())||!ledger.owns(data.id,q,state))continue;
                if(q.equals(player.blockPosition().below())||!level.getEntities((net.minecraft.world.entity.Entity)null,new AABB(q.above()),e->e.isAlive()).isEmpty())continue;
                boolean protectedAbove=false;
                for(Direction side:Direction.values()){
                    var near=level.getBlockState(q.relative(side));
                    if(near.hasBlockEntity()||!near.getFluidState().isEmpty()||near.getBlock() instanceof net.minecraft.world.level.block.FallingBlock
                        ||!near.isAir()&&!planned.contains(q.relative(side))&&!near.isCollisionShapeFullBlock(level,q.relative(side))){protectedAbove=true;break;}
                }
                if(!protectedAbove&&level.setBlockAndUpdate(q,net.minecraft.world.level.block.Blocks.AIR.defaultBlockState())){placed.remove(idx);removed++;}
                continue;
            }
            if(piece.matches(state))continue;
            if(mode==2)fail("复核发现缺块",q);
            if(protectedArea(q))fail("已受保护，施工暂停",q);
            if(!state.isAir())fail("已有方块，已暂停",q);
            if(q.getY()==origin.getY()&&!level.getBlockState(q.below()).isFaceSturdy(level,q.below(),Direction.UP))fail("地面不平",q);
            if(mode==0)continue;
            if(!level.getEntities((net.minecraft.world.entity.Entity)null,new AABB(q),e->e.isAlive()&&e.isPickable()).isEmpty())fail("有实体占位",q);
            if(!level.setBlockAndUpdate(q,piece.expected())||!level.getBlockState(q).equals(piece.expected()))fail("无法放置",q);
            ledger.own(data.id,q,piece.expected());placed.add(idx);
        }
        return end;
    }
    void placed(int index){
        if(incomplete.get(index)){
            incomplete.clear(index);var id=BuiltInRegistries.BLOCK.getKey(pieces.get(index).block()).getPath();
            remaining.computeIfPresent(id,(key,n)->n<=1?null:n-1);
        }
        checked=index+1;if(checked%32==0)checkpoint("生存施工");
    }
    String outcome(){return undo?"已撤回 "+removed+" 块，保留未核实位置":"复核完成 · "+design.title()+" · "+design.cells().size()+" 块";}
    boolean tick(Minecraft m){
        if(survival!=null){
            if(survival.tick(m)){complete=true;checked=pieces.size();checkpoint("生存施工已复核");return true;}
            return false;
        }
        if(!m.player.isCreative())throw new IllegalStateException("已退出创造模式");
        if(batch!=null){
            if(!batch.isDone())return false;
            try{cursor=batch.join();}catch(CompletionException e){
                if(e.getCause() instanceof IllegalStateException ex)throw ex;
                throw new IllegalStateException("世界写入失败，已暂停");
            }
            batch=null;
            if(phase==1){
                checked=cursor;
                if((cursor%256)==0 || cursor==pieces.size())checkpoint(progress());
            }
            if(undo&&cursor==pieces.size()){checked=0;resetSurvey();checkpoint("已执行局部撤销");return true;}
            if(cursor==pieces.size()){
                cursor=0;phase++;
                if(phase==3){complete=true;checked=pieces.size();checkpoint("已逐块验证");return true;}
            }
        }
        int start=cursor,mode=phase,end=Math.min(pieces.size(),start+(mode==1||mode==3?16:512)),stamp=generation;
        var server=m.getSingleplayerServer();
        var dimension=m.level.dimension();
        var player=m.player.getUUID();
        batch=server.submit(()->{
            var level=server.getLevel(dimension);
            if(level==null)throw new IllegalStateException("世界已关闭");
            return apply(level,mode,start,end,stamp,player);
        });
        return false;
    }
}
