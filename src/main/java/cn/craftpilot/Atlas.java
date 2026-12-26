package cn.craftpilot;
import java.nio.file.*;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;

final class Atlas {
    record Point(int x,int y,int z,String block,long time){
        BlockPos pos(){return new BlockPos(x,y,z);}
    }
    record Region(int x1,int z1,int x2,int z2){
        boolean contains(BlockPos q){return q.getX()>=x1&&q.getX()<=x2&&q.getZ()>=z1&&q.getZ()<=z2;}
    }
    static class Data {
        List<Region> areas=new ArrayList<>();
        Point corner;
        TreeMap<String,Point> places=new TreeMap<>();
        List<Point> trail=new ArrayList<>();
        Integer radius=0;Point origin;
        LinkedHashMap<String,Point> visited=new LinkedHashMap<>();
        Map<String,Map<String,Integer>> stock=new TreeMap<>();
    }
    private static final Set<Long> hazards=new HashSet<>();
    private static final List<BlockPos> zones=new ArrayList<>();
    private static int cursor;
    private static void index(){
        hazards.clear();zones.clear();
        data.places.forEach((k,v)->{if(k.startsWith("危险"))hazards.add(v.pos().asLong());if(k.startsWith("禁区"))zones.add(v.pos());});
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
            index();cursor=0;Cartography.enter(m);
        }
        return data;
    }
    static void save(){index();Journal.save(file(),data);}
    static boolean outside(BlockPos p){
        if(data.origin==null||data.radius==null||data.radius<=0)return false;
        long dx=(long)p.getX()-data.origin.x,dz=(long)p.getZ()-data.origin.z;
        return dx*dx+dz*dz>(long)data.radius*data.radius;
    }
    static void fence(Minecraft m,int radius){
        var a=load(m);a.radius=radius;a.origin=radius==0?null:point(m.player.blockPosition(),"");save();
    }
    static Point point(BlockPos q,String id){return new Point(q.getX(),q.getY(),q.getZ(),id,System.currentTimeMillis());}
    static void mark(Minecraft m,String name,BlockPos q,boolean check){
        if(!name.matches("[一-龥a-zA-Z0-9_·-]{1,48}"))throw new IllegalStateException("地点名称应为 1 至 24 个字");
        var a=load(m);if(a.places.size()>=1024&&!a.places.containsKey(name))throw new IllegalStateException("路标已满，请先清理旧标记");
        var old=a.places.put(name,point(q,check?Pilot.block(m,q):""));
        if(old!=null&&!old.pos().equals(q))a.stock.remove(name);
        if(check||name.startsWith("危险")||name.startsWith("禁区"))Cartography.remove(m,name);
        else Cartography.note(m,name,q);save();
    }
    static void forget(Minecraft m,String name){load(m).places.remove(name);data.stock.remove(name);Cartography.remove(m,name);save();}
    static String area(Minecraft m,String action,BlockPos p){
        var a=load(m);
        if(action.equals("area_begin")){a.corner=point(p,"");save();return "已记录禁区第一角 "+p.toShortString();}
        if(action.equals("area_undo")){
            if(a.areas.isEmpty())throw new IllegalStateException("没有矩形禁区");
            a.areas.removeLast();save();return "已撤销上一块矩形禁区";
        }
        if(a.corner==null||a.areas.size()>=32)throw new IllegalStateException("请先选择第一角，最多32块矩形禁区");
        var c=a.corner.pos();
        if(Math.abs(c.getX()-p.getX())>256||Math.abs(c.getZ()-p.getZ())>256)throw new IllegalStateException("禁区跨度超过256格");
        var r=new Region(Math.min(c.getX(),p.getX()),Math.min(c.getZ(),p.getZ()),Math.max(c.getX(),p.getX()),Math.max(c.getZ(),p.getZ()));
        a.areas.add(r);a.corner=null;save();return "已保护 "+(1+r.x2-r.x1)+"×"+(1+r.z2-r.z1)+" 格 · 全高度";
    }
    static boolean forbidden(BlockPos q){
        for(var region:data.areas)if(region.contains(q))return true;
        if(outside(q)||hazards.contains(q.asLong()))return true;
        for(var p:zones)if(p.distSqr(q)<=16)return true;
        return false;
    }
    static boolean crossing(Minecraft m){
        var p=m.player;
        var delta=p.getDeltaMovement();
        if(delta.horizontalDistanceSqr()<0.0001)return false;
        var start=p.position();
        var here=p.blockPosition();
        for(int i=1;i<=4;i++){
            var q=BlockPos.containing(start.add(delta.scale(i*.5)));
            if(outside(q)&&!outside(here))return true;
            for(var r:data.areas)if(r.contains(q)&&!r.contains(here))return true;
            for(var z:zones)if(q.distSqr(z)<=16&&q.distSqr(z)<here.distSqr(z))return true;
        }
        return false;
    }
    static boolean restricted(){return !data.areas.isEmpty()||!zones.isEmpty()||data.origin!=null&&data.radius!=null&&data.radius>0;}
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
        var keys=new ArrayList<>(a.places.keySet());
        for(int i=0;i<Math.min(24,keys.size());i++){
            if(cursor>=keys.size())cursor=0;
            String name=keys.get(cursor++);var v=a.places.get(name);
            if(v!=null&&!v.block.isEmpty()&&m.level.isLoaded(v.pos())&&!Pilot.block(m,v.pos()).equals(v.block)){
                a.places.remove(name);a.stock.remove(name);changed=true;
            }
        }
        String cell=Math.floorDiv(here.getX(),8)+"_"+Math.floorDiv(here.getY(),8)+"_"+Math.floorDiv(here.getZ(),8);
        if(!a.visited.containsKey(cell)){
            a.visited.put(cell,point(here,m.level.canSeeSky(here)?"地表":"地下"));
            while(a.visited.size()>2048)a.visited.remove(a.visited.keySet().iterator().next());
            changed=true;
        }
        if(!Combat.threat(m)&&new Navigator.Terrain(m.level).stand(here)&&(a.trail.isEmpty()||a.trail.getLast().pos().distSqr(here)>64)){
            a.trail.add(point(here,""));if(a.trail.size()>120)a.trail.removeFirst();changed=true;
        }
        if(m.hitResult instanceof net.minecraft.world.phys.BlockHitResult h&&h.getType()==net.minecraft.world.phys.HitResult.Type.BLOCK){
            var q=h.getBlockPos();String id=Pilot.block(m,q);
            String key=id.endsWith("_log")?"林地":id.endsWith("_ore")?"矿石":id.endsWith("crafting_table")?"工作台":id.endsWith("_bed")?"床":
                id.endsWith("furnace")?"熔炉":id.endsWith("nether_portal")?"传送门":id.endsWith("lava")?"危险":null;
            if(id.endsWith(":farmland"))key="农田";
            if(id.endsWith(":water"))key="水源";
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
