package cn.craftpilot;

import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.phys.AABB;

/** Walk into vanilla pickup range. The caller checks its own inventory, even if the entity disappeared. */
final class DropPickup implements RunStep {
    private static final int BUDGET=96;
    static AABB previewBox;
    static net.minecraft.world.phys.Vec3 previewStand;
    static long previewUntil;
    private static DropPickup showing;
    final ItemEntity item;
    private final SprintLine.Keys controls=new SprintLine.Keys();
    private Navigator detour;
    private BlockPos aimed;
    private int age,waiting,checked,stalled,jumps,walkTicks,runTicks,initial=-1;
    private boolean recorded;
    private net.minecraft.world.phys.Vec3 shared;
    private int group=1,gone;private List<ItemEntity> companions=List.of();
    private String terrain="未分类";
    static boolean fits(Minecraft m,ItemEntity e){
        var inv=m.player.getInventory();var incoming=e.getItem();
        if(inv.getFreeSlot()>=0)return true;
        for(int i=0;i<36;i++){
            var s=inv.getItem(i);
            if(s.getCount()<s.getMaxStackSize()&&net.minecraft.world.item.ItemStack.isSameItemSameComponents(s,incoming))return true;
        }
        return false;
    }
    static DropPickup choose(Minecraft m,List<ItemEntity> candidates){
        var p=m.player;var box=p.getBoundingBox();
        var items=candidates.stream().filter(e->fits(m,e)).sorted(Comparator.comparingDouble(p::distanceToSqr)).limit(20).toList();
        if(items.isEmpty())return null;
        var result=new DropPickup(items.getFirst());
        if(items.size()==1)return result;
        var grid=new Navigator.Terrain(m.level);double best=Double.MAX_VALUE;
        for(var a:items)for(var b:items){
            if(!a.onGround()||!b.onGround()||a.distanceToSqr(b)>10)continue;
            double x=(a.getX()+b.getX())/2,z=(a.getZ()+b.getZ())/2;
            double dx=x-p.getX(),dz=z-p.getZ(),dist=Math.hypot(dx,dz);
            if(dist>8)continue;
            var moved=box.move(dx,0,dz).deflate(.12,0,.12);
            int count=0;ItemEntity first=null;
            for(var e:items)if(e.onGround()&&touches(moved,e.getBoundingBox())){count++;if(first==null)first=e;}
            if(count<2||count<result.group||count==result.group&&dist>=best)continue;
            if(!SprintLine.clear(grid,p.getX(),p.getZ(),dx,dz,p.blockPosition().getY(),dist,false))continue;
            result=new DropPickup(first);result.shared=p.position().add(dx,0,dz);result.group=count;best=dist;
        }
        if(result.shared!=null){
            var v=result.shared;var goal=box.move(v.x-p.getX(),0,v.z-p.getZ());
            result.companions=items.stream().filter(e->touches(goal,e.getBoundingBox())).toList();
        }
        return result;
    }
    private final String id;
    private double best=Double.MAX_VALUE;
    private String message="接近掉落物";
    private final boolean shaft;
    DropPickup(ItemEntity item){this(item,false);}
    DropPickup(ItemEntity item,boolean shaft){this.item=item;this.shaft=shaft;this.id=SurvivalHands.item(item.getItem());}
    boolean groupPending(){return shared!=null&&companions.stream().anyMatch(e->e.isAlive());}
    public String status(){return message;}
    private void stop(Minecraft m){
        controls.stop(m);
        if(detour!=null){detour.cancel(m);detour=null;}
    }
    public void cancel(Minecraft m){
        if(showing==this){showing=null;previewBox=null;previewStand=null;previewUntil=0;}
        stop(m);
        if(recorded||initial<0||m.player==null||m.level==null)return;
        recorded=true;
        var data=new LinkedHashMap<String,Object>();
        data.put("terrain",terrain);data.put("group",group);
        int delta=Workshop.count(m,id)-initial;
        data.put("outcome",delta>0?"入包":!item.isAlive()?"消失未入包":"中断");
        data.putAll(Map.of("item",id,"ticks",age,"walk",walkTicks,"sprint",runTicks,"jumps",jumps,
            "nodes",checked,"inventoryDelta",Workshop.count(m,id)-initial,"entityGone",!item.isAlive()));
        if(Pilot.run!=null)Pilot.run.j.recorder.write(m,Pilot.run.j,"pickup",data);
        if(Pilot.job!=null)Pilot.job.event("pickup",data);
    }
    private boolean fail(Minecraft m,String reason){
        cancel(m);throw new IllegalStateException(reason);
    }
    static boolean touches(AABB player,AABB drop){return player.inflate(1,.5,1).intersects(drop);}
    private static boolean headroom(Navigator.Grid grid,BlockPos pos){
        return grid.open(pos.above(2))&&grid.open(pos.above(3));
    }
    private static boolean reachable(Navigator.Grid grid,AABB body,AABB target,BlockPos q){
        var at=body.move(q.getX()+.5-body.getCenter().x,q.getY()-body.minY,q.getZ()+.5-body.getCenter().z);
        return touches(at,target)||headroom(grid,q)&&touches(at.move(0,1.12,0),target);
    }
    public boolean tick(Minecraft m){
        var p=m.player;
        if(p==null||m.level==null||item.level()!=m.level||!p.isAlive()||p.isPassenger()||p.isInLava()
                ||p.isInWater()||p.isOnFire()||p.getAbilities().flying||p.fallDistance>1.6)
            return fail(m,"拾取路线不安全");
        if(initial<0&&id.matches("[a-z0-9_]{1,64}"))initial=Workshop.count(m,id);
        if(age==0){
            var q=item.blockPosition().below();terrain=Pilot.block(m,q).endsWith("_leaves")?"树叶":
                java.util.stream.Stream.of(q.north(),q.south(),q.east(),q.west()).anyMatch(v->Pilot.block(m,v.above()).endsWith("_log"))?"树根":
                q.getY()+1!=p.blockPosition().getY()||java.util.stream.Stream.of(q.north(),q.south(),q.east(),q.west()).anyMatch(v->m.level.getBlockState(v).isAir())?"斜坡":"平地";
        }
        if(!item.isAlive()&&groupPending()&&age<60&&shared.distanceToSqr(p.position())>.06&&p.onGround()){
            double x=shared.x-p.getX(),z=shared.z-p.getZ();
            if(SprintLine.clear(new Navigator.Terrain(m.level),p.getX(),p.getZ(),x,z,p.blockPosition().getY(),Math.hypot(x,z),false)){
                p.setYRot((float)Math.toDegrees(Math.atan2(-x,z)));controls.set(m,true,false,false);walkTicks++;age++;message="顺路拾取同组物品";return false;
            }
        }
        if(!item.isAlive()||item.getItem().isEmpty()){
            stop(m);if(initial>=0&&Workshop.count(m,id)<=initial&&++gone<=6)return false;
            cancel(m);return true;
        }
        if(++age>180)return fail(m,"拾取超时");
        var body=p.getBoundingBox();var box=item.getBoundingBox();
        if(shared!=null&&(!touches(body.move(shared.x-p.getX(),0,shared.z-p.getZ()),box)||age>40||shared.distanceToSqr(p.position())<.04))shared=null;
        if(touches(body,box)&&shared==null){
            stop(m);message="已在拾取范围，等待背包更新";
            if(++waiting>26)return fail(m,"掉落物未进入背包");
            return false;
        }
        waiting=0;
        var grid=new Navigator.Terrain(m.level);
        var here=p.blockPosition();
        var center=shared!=null?shared:box.getCenter();
        if(Control.cfg.route){
            showing=this;previewBox=box;previewStand=shared!=null?shared:detour!=null&&!Navigator.preview.isEmpty()?net.minecraft.world.phys.Vec3.atBottomCenterOf(Navigator.preview.getLast()):center;
            previewUntil=System.currentTimeMillis()+300;
        }
        if(!item.onGround()&&item.getDeltaMovement().y<-.02){
            var v=item.getDeltaMovement();var pos=center;
            for(int i=0;i<6;i++){
                var next=pos.add(v);
                if(!grid.open(BlockPos.containing(next)))break;
                pos=next;v=v.add(0,-.04,0).scale(.98);
            }
            center=pos;
        }
        double dx=center.x-p.getX(),dz=center.z-p.getZ(),distance=Math.hypot(dx,dz);
        if(distance>18)return fail(m,"掉落物已超出附近范围");
        if(detour!=null){
            if(!aimed.equals(item.blockPosition())&&p.onGround()){stop(m);stalled=0;best=Double.MAX_VALUE;}
            else{
                if(detour.tick(m)){stop(m);stalled=0;best=Double.MAX_VALUE;}
                message="短距离绕行 · 已检查 "+checked+" 格";return false;
            }
        }
        if(!p.onGround()){controls.stop(m);message="等待落地";return false;}
        boolean falling=!item.onGround()&&Math.abs(item.getDeltaMovement().y)>.025;
        boolean higher=box.minY>=body.maxY+.5;
        if(higher&&touches(body.move(0,1.12,0),box)&&!falling&&jumps<2
                &&SprintLine.clear(grid,p.getX(),p.getZ(),0,0,here.getY(),0,true)){
            controls.stop(m);if(p.getDeltaMovement().horizontalDistance()>.06)return false;
            controls.set(m,false,false,true);jumps++;message="跳起拾取";return false;
        }
        if(distance<best-.04){best=distance;stalled=0;}else stalled++;
        // Stop before the item's block. It can be occupied, in the air, or just over an edge.
        double left=Math.max(0,distance-(shared!=null?.10:1.04));
        boolean heightOK=box.maxY>body.minY-.5&&(box.minY<body.maxY+.5||falling||box.minY<body.maxY+1.62);
        if(heightOK&&left>.01&&stalled<9&&SprintLine.clear(grid,p.getX(),p.getZ(),dx,dz,here.getY(),left,false)){
            p.setYRot((float)Math.toDegrees(Math.atan2(-dx,dz)));
            boolean sprint=left>2.25&&SprintLine.canRun(m);
            if(sprint)runTicks++;else walkTicks++;
            controls.set(m,true,sprint,false);message=sprint?"疾跑拾取":"直走拾取";
            return false;
        }
        controls.stop(m);
        if(falling&&age<32){message="跟踪掉落位置";return false;}
        if(shaft)return fail(m,"保留矿道返程路线");
        if(!grid.stand(here)||checked>=BUDGET)return fail(m,"附近没有安全的拾取位置");
        var search=new Navigator.Search(here,item.blockPosition(),0,Set.of());
        var path=search.step(grid,BUDGET-checked,q->!q.equals(here)&&reachable(grid,body,box,q));
        checked+=search.visited;
        if(path==null||path.isEmpty())return fail(m,"附近没有可达的拾取位置");
        aimed=item.blockPosition();detour=Navigator.localRoute(m,path);
        message="绕过障碍拾取 · 已检查 "+checked+" 格";return false;
    }
}
