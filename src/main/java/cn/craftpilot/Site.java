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
    record Blueprint(String world,String id,String request,String raw,int x,int y,int z,int direction){}
    record Checkpoint(int checked,int total,boolean complete,String reason){}
    record Piece(BlockPos pos,Block block,String stage){}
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
            pieces.add(new Piece(at(c.x(),c.y(),c.z()-minZ),block,c.stage()));
            amounts.merge(c.block(),1,Integer::sum);
        }
    }
    BlockPos at(int x,int y,int z){return origin.relative(face.getClockWise(),x).above(y).relative(face,z);}
    static void preview(Minecraft m,String goal,String raw,Design d){
        preview(m,goal,raw,d,m.player.blockPosition(),m.player.getDirection());
    }
    static void preview(Minecraft m,String goal,String raw,Design d,BlockPos base,Direction facing){
        var loc=base.relative(facing,4);
        String world=Journal.world(m),id=UUID.randomUUID().toString();
        Site s=new Site(new Blueprint(world,id,goal,raw,loc.getX(),loc.getY(),loc.getZ(),facing.get2DDataValue()),d);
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
        Site s=new Site(stored,Design.parse(stored.raw));
        if(Files.isRegularFile(dir.resolve("progress.json"))){
            var c=Journal.JSON.fromJson(Files.readString(dir.resolve("progress.json")),Checkpoint.class);
            s.checked=c.checked;s.complete=c.complete;
        }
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
        Journal.save(dir().resolve("progress.json"),new Checkpoint(checked,pieces.size(),complete,why));
    }
    void pause(String why){
        cancelled=true;generation++;
        if(!complete)checkpoint(why);
    }
    void begin(Minecraft m){
        if(!Sense.solo(m) || !m.player.isCreative())throw new IllegalStateException("蓝图施工仅限单人创造模式");
        if(!Journal.world(m).equals(world) || m.player.blockPosition().distSqr(origin)>80*80)throw new IllegalStateException("请回到原施工地点附近");
        if(complete)throw new IllegalStateException("该项目已经完工");
        cancelled=false;generation++;batch=null;cursor=phase=0;
        checkpoint("检查场地");
    }
    String dimensions(){return (maxX-minX+1)+" × "+(maxZ-minZ+1)+" × "+height;}
    String progress(){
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
        for(int i=start;i<end;i++){
            if(cancelled||stamp!=generation)return i;
            var piece=pieces.get(i);
            var q=piece.pos();
            if(!level.isInWorldBounds(q)||!level.getWorldBorder().isWithinBounds(q)||!level.isLoaded(q))fail("超出已加载范围",q);
            var state=level.getBlockState(q);
            if(state.is(piece.block))continue;
            if(mode==2)fail("复核发现缺块",q);
            if(!state.isAir())fail("已有方块，已暂停",q);
            if(q.getY()==origin.getY()&&!level.getBlockState(q.below()).isFaceSturdy(level,q.below(),Direction.UP))fail("地面不平",q);
            if(mode==0)continue;
            if(!level.getEntities((net.minecraft.world.entity.Entity)null,new AABB(q),e->e.isAlive()&&e.isPickable()).isEmpty())fail("有实体占位",q);
            if(!level.setBlockAndUpdate(q,piece.block.defaultBlockState()))fail("无法放置",q);
        }
        return end;
    }
    boolean tick(Minecraft m){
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
            if(cursor==pieces.size()){
                cursor=0;phase++;
                if(phase==3){complete=true;checked=pieces.size();checkpoint("已逐块验证");return true;}
            }
        }
        int start=cursor,mode=phase,end=Math.min(pieces.size(),start+(mode==1?16:512)),stamp=generation;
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
