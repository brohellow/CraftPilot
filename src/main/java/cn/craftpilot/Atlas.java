package cn.craftpilot;
import java.nio.file.*;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;

final class Atlas {
    record Point(int x,int y,int z,String block,long time){
        BlockPos pos(){return new BlockPos(x,y,z);}
    }
    static class Data {
        TreeMap<String,Point> places=new TreeMap<>();
        List<Point> trail=new ArrayList<>();
        Map<String,Map<String,Integer>> stock=new TreeMap<>();
    }
    static String world="";
    static Data data=new Data();
    static Path file(){return Journal.project(world).resolve("atlas.json");}
    static Data load(Minecraft m){
        String id=Journal.world(m);
        if(!id.equals(world)){
            world=id;data=new Data();
            try{if(Files.exists(file()))data=Objects.requireNonNull(Journal.JSON.fromJson(Files.readString(file()),Data.class));}
            catch(Exception e){world="";throw new IllegalStateException("地点记录损坏，已停止写入");}
        }
        return data;
    }
    static void save(){Journal.save(file(),data);}
    static Point point(BlockPos q,String id){return new Point(q.getX(),q.getY(),q.getZ(),id,System.currentTimeMillis());}
    static void mark(Minecraft m,String name,BlockPos q,boolean check){
        if(!name.matches("[一-龥a-zA-Z0-9_·-]{1,48}"))throw new IllegalStateException("地点名称应为 1 至 24 个字");
        load(m).places.put(name,point(q,check?Pilot.block(m,q):""));save();
    }
    static void forget(Minecraft m,String name){load(m).places.remove(name);data.stock.remove(name);save();}
    static boolean forbidden(BlockPos q){
        for(var e:data.places.entrySet()){
            if(e.getKey().startsWith("禁区")&&e.getValue().pos().distSqr(q)<=16)return true;
            if(e.getKey().startsWith("危险")&&e.getValue().pos().equals(q))return true;
        }
        return false;
    }
    static boolean restricted(){return data.places.keySet().stream().anyMatch(k->k.startsWith("禁区"));}
    static int tick,warning;
    static void dangers(Minecraft m){
        if(m.player==null||m.level==null||!Sense.solo(m)||++warning%30!=0)return;
        var a=load(m);var here=m.player.blockPosition();
        for(var q:BlockPos.withinManhattan(here,3,2,3)){
            if(!m.level.isLoaded(q))continue;
            var state=m.level.getBlockState(q);
            if(state.is(net.minecraft.world.level.block.Blocks.LAVA)||state.is(net.minecraft.world.level.block.Blocks.POWDER_SNOW)
                ||state.is(net.minecraft.world.level.block.Blocks.MAGMA_BLOCK)||state.is(net.minecraft.world.level.block.Blocks.FIRE)){
                String key="危险"+Math.floorDiv(q.getX(),8)+"_"+Math.floorDiv(q.getZ(),8);
                if(!a.places.containsKey(key)){
                    mark(m,key,q.immutable(),true);Pilot.notice(m,"已记录附近危险 "+Pilot.block(m,q));
                }
                break;
            }
        }
    }
    static void observe(Minecraft m){
        if(++tick%40!=0||!Sense.solo(m)||m.level==null||m.player==null||!m.player.onGround())return;
        var here=m.player.blockPosition();var a=load(m);boolean changed=false;
        if(a.places.entrySet().removeIf(e->!e.getValue().block.isEmpty()&&m.level.isLoaded(e.getValue().pos())&&!Pilot.block(m,e.getValue().pos()).equals(e.getValue().block)))changed=true;
        if(!Combat.threat(m)&&new Navigator.Terrain(m.level).stand(here)&&(a.trail.isEmpty()||a.trail.getLast().pos().distSqr(here)>64)){
            a.trail.add(point(here,""));if(a.trail.size()>120)a.trail.removeFirst();changed=true;
        }
        if(m.hitResult instanceof net.minecraft.world.phys.BlockHitResult h&&h.getType()==net.minecraft.world.phys.HitResult.Type.BLOCK){
            var q=h.getBlockPos();String id=Pilot.block(m,q);
            String key=id.endsWith("_log")?"林地":id.endsWith("_ore")?"矿石":id.endsWith("crafting_table")?"工作台":id.endsWith("_bed")?"床":
                id.endsWith("furnace")?"熔炉":id.endsWith("nether_portal")?"传送门":id.endsWith("lava")?"危险":null;
            if(key!=null&&!q.equals(a.places.containsKey(key)?a.places.get(key).pos():null)){a.places.put(key,point(q,id));changed=true;}
        }
        if(changed)save();
    }
    static BlockPos at(Minecraft m,String key){
        var pt=load(m).places.get(key);
        if(pt==null)throw new IllegalStateException("本存档与维度未记录 "+key);
        if(!pt.block.isEmpty()&&m.level.isLoaded(pt.pos())&&!Pilot.block(m,pt.pos()).equals(pt.block)){
            forget(m,key);throw new IllegalStateException("记录的方块已改变");
        }
        return pt.pos();
    }
    static final class Travel implements RunStep {
        final BlockPos dest;final double radius;Navigator leg;int legs;boolean last;int wait;
        Travel(BlockPos q,double r){dest=q.immutable();radius=r;}
        public String status(){return "第 "+legs+" 段 · "+(leg==null?"等待地形加载":leg.status());}
        public void cancel(Minecraft m){if(leg!=null)leg.cancel(m);}
        public boolean tick(Minecraft m){
            if(leg!=null){
                if(!leg.tick(m))return false;
                leg.cancel(m);leg=null;if(last)return true;
            }
            if(legs>=96)throw new IllegalStateException("已达分段上限");
            var q=m.player.blockPosition();double dist=Math.sqrt(q.distSqr(dest));
            if(dist<60&&m.level.isLoaded(dest)){last=true;leg=new Navigator(dest,radius);}
            else{
                if(wait++%15!=0)return false;
                var grid=new Navigator.Terrain(m.level);
                double r=Math.min(40/dist,1);
                var c=q.offset((int)((dest.getX()-q.getX())*r),0,(int)((dest.getZ()-q.getZ())*r));
                for(var p:BlockPos.withinManhattan(c,8,8,8)){
                    if(p.distSqr(dest)>=(dist-4)*(dist-4)||!grid.stand(p))continue;
                    leg=new Navigator(p.immutable(),1);break;
                }
                if(leg==null){if(wait>=120)throw new IllegalStateException("前方地形未加载或没有安全落点");return false;}
            }
            wait=0;legs++;return false;
        }
    }
}
