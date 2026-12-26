package cn.craftpilot;

import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.phys.AABB;

/** Walk into vanilla pickup range. The caller checks its own inventory, even if the entity disappeared. */
final class DropPickup implements RunStep {
    private static final int BUDGET=96;
    final ItemEntity item;
    private final SprintLine.Keys controls=new SprintLine.Keys();
    private Navigator detour;
    private BlockPos aimed;
    private int age,waiting,checked,stalled,jumps,walkTicks,runTicks,initial=-1;
    private boolean recorded;
    private final String id;
    private double best=Double.MAX_VALUE;
    private String message="接近掉落物";
    private final boolean shaft;
    DropPickup(ItemEntity item){this(item,false);}
    DropPickup(ItemEntity item,boolean shaft){this.item=item;this.shaft=shaft;this.id=SurvivalHands.item(item.getItem());}
    public String status(){return message;}
    private void stop(Minecraft m){
        controls.stop(m);
        if(detour!=null){detour.cancel(m);detour=null;}
    }
    public void cancel(Minecraft m){
        stop(m);
        if(recorded||initial<0||m.player==null||m.level==null)return;
        recorded=true;
        var data=Map.of("item",id,"ticks",age,"walk",walkTicks,"sprint",runTicks,"jumps",jumps,
            "nodes",checked,"inventoryDelta",Workshop.count(m,id)-initial,"entityGone",!item.isAlive());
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
        if(!item.isAlive()||item.getItem().isEmpty()){cancel(m);return true;}
        if(++age>180)return fail(m,"拾取超时");
        var body=p.getBoundingBox();var box=item.getBoundingBox();
        if(touches(body,box)){
            stop(m);message="已在拾取范围，等待背包更新";
            if(++waiting>26)return fail(m,"掉落物未进入背包");
            return false;
        }
        waiting=0;
        var grid=new Navigator.Terrain(m.level);
        var here=p.blockPosition();
        var center=box.getCenter();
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
        double left=Math.max(0,distance-1.04);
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
