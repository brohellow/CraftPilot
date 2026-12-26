package cn.craftpilot;

import java.util.*;
import java.util.function.Predicate;
import net.minecraft.client.Minecraft;
import net.minecraft.core.*;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.monster.Blaze;
import net.minecraft.world.entity.projectile.EyeOfEnder;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.*;
import static cn.craftpilot.SurvivalHands.*;

/** Travel using the client's loaded chunks, visible projectiles, and ordinary player interactions. */
final class GateRoute implements RunStep {
    private final String mode;
    private final BlockPos home;
    private RunStep move;
    private Workshop equip;
    private PortalBuild build;
    private int ticks,delay,wait,turn,leg,manualTicks,throwsMade,eyeAge,eyeId=-1,misses,waterRetry;
    private boolean pressing,entering,verify,climbing;
    private BlockPos destination,portal,frame,approach,eyeGoal,spawner,landmark,stairs;
    private double radius,heading=Double.NaN,eyeRange=540;
    private Vec3 cast,flight;
    private double uncertain=Double.NaN;
    private final Set<Integer> oldEyes=new HashSet<>();
    private final Set<BlockPos> visited=new HashSet<>();
    private String message="检查维度与已加载区块",routeName;
    private static final Predicate<BlockState> NETHER=s->s.is(Blocks.NETHER_PORTAL);
    private static final Predicate<BlockState> END=s->s.is(Blocks.END_PORTAL);
    private static final Predicate<BlockState> FRAMES=s->s.is(Blocks.END_PORTAL_FRAME);
    private static final Predicate<BlockState> EMPTY=s->FRAMES.test(s)&&!s.getValue(EndPortalFrameBlock.HAS_EYE);
    private static final Predicate<BlockState> FORT=s->s.is(Blocks.NETHER_BRICKS)||s.is(Blocks.NETHER_BRICK_FENCE);
    private static final Predicate<BlockState> SPAWNER=s->s.is(Blocks.SPAWNER);

    GateRoute(String mode){this(mode,null);}
    GateRoute(String mode,BlockPos target){
        if(!Set.of("nether","fortress","home","stronghold","exit").contains(mode))
            throw new IllegalArgumentException("未知维度旅程 "+mode);
        this.mode=mode;home=target==null?null:target.immutable();
    }
    public String status(){return message;}
    public boolean mining(){return move!=null&&move.mining();}
    boolean swimming(){return move instanceof WaterCrossing;}
    public boolean ownsScreen(Minecraft m){return move!=null&&move.ownsScreen(m);}
    private void release(Minecraft m){
        if(pressing){m.options.keyUp.setDown(false);m.options.keyJump.setDown(false);pressing=false;}
    }
    private void stopMoving(Minecraft m){
        if(move!=null)move.cancel(m);
        move=null;release(m);
    }
    public void cancel(Minecraft m){
        stopMoving(m);
        if(build!=null)build.cancel(m);
        if(equip!=null)equip.cancel(m);
        equip=null;
    }
    /** Release keys and item swaps during combat. Completed placements, an in-flight eye and
     * the last observed bearing remain in memory. Re-select the walk-in point on resumption. */
    void suspend(Minecraft m){
        cancel(m);
        approach=stairs=null;climbing=entering=false;manualTicks=0;
        if(!verify)wait=0;
        turn=misses=0;
        delay=4;
    }
    private static double flat(BlockPos a,BlockPos b){
        return Math.hypot(a.getX()-b.getX(),a.getZ()-b.getZ());
    }
    /** Section palettes let us skip air, stone, etc. without loading or generating any chunk. */
    static BlockPos nearest(Minecraft m,Predicate<BlockState> wanted,int range,Set<BlockPos> skip){
        return nearest(m,wanted,range,skip,pos->true);
    }
    static BlockPos nearest(Minecraft m,Predicate<BlockState> wanted,int range,Set<BlockPos> skip,Predicate<BlockPos> accept){
        BlockPos here=m.player.blockPosition(),best=null;
        double distance=Double.MAX_VALUE;
        int cx=here.getX()>>4,cz=here.getZ()>>4;
        for(int x=cx-range;x<=cx+range;x++)for(int z=cz-range;z<=cz+range;z++){
            var chunk=m.level.getChunkSource().getChunkNow(x,z);
            if(chunk==null)continue;
            var sections=chunk.getSections();
            for(int i=0;i<sections.length;i++){
                var section=sections[i];
                if(section.hasOnlyAir()||!section.maybeHas(wanted))continue;
                int base=m.level.getSectionYFromSectionIndex(i)<<4;
                for(int j=0;j<4096;j++){
                    int dx=j&15,dz=(j>>4)&15,dy=j>>8;
                    if(!wanted.test(section.getBlockState(dx,dy,dz)))continue;
                    var pos=new BlockPos((x<<4)+dx,base+dy,(z<<4)+dz);
                    double d=here.distSqr(pos);
                    if(d>=distance||skip.contains(pos)||!accept.test(pos))continue;
                    if(wanted==FORT&&(d<144||skip.stream().anyMatch(old->old.distSqr(pos)<144)))continue;
                    if(wanted==SPAWNER&&!isFortSpawner(m,pos))continue;
                    best=pos;distance=d;
                }
            }
        }
        return best;
    }
    private static boolean isFortSpawner(Minecraft m,BlockPos pos){
        for(var q:BlockPos.withinManhattan(pos,3,2,3))
            if(FORT.test(m.level.getBlockState(q)))return true;
        return false;
    }
    static BlockPos nearNetherGate(Minecraft m){return nearest(m,NETHER,4,Set.of());}
    static BlockPos nearExit(Minecraft m){return nearest(m,END,7,Set.of());}
    static boolean nearFrames(Minecraft m){return nearest(m,FRAMES,6,Set.of())!=null;}
    private void walk(BlockPos q,double r,String label){
        destination=q;radius=r;routeName=label;message=label;
        move=new Navigator(q,r);
    }
    private void travel(Minecraft m,BlockPos target,double r,String label){
        BlockPos here=m.player.blockPosition();
        if(cross(m,target,false))return;
        if(flat(here,target)<=58){
            if(here.distSqr(target)>90*90){
                routeName=message=label;destination=target;radius=r;
                move=new Quarry(target,r);return;
            }
            walk(target,r,label);return;
        }
        double angle=Math.atan2(target.getZ()-here.getZ(),target.getX()-here.getX());
        leg(m,angle,label);
    }
    private void leg(Minecraft m,double angle,String label){
        var grid=new Navigator.Terrain(m.level);
        BlockPos here=m.player.blockPosition();
        if(eyeGoal!=null&&cross(m,eyeGoal,false))return;
        for(int i=turn;i<9;i++){
            double a=angle+Math.toRadians((i%2==1?1:-1)*((i+1)/2)*20);
            int max=eyeGoal==null?44:Math.clamp((int)flat(here,eyeGoal),10,44);
            for(int n:new int[]{max,Math.min(max,28),Math.min(max,16)}){
                BlockPos center=here.offset((int)Math.round(n*Math.cos(a)),0,(int)Math.round(n*Math.sin(a)));
                if(!m.level.isLoaded(center))continue;
                for(var q:BlockPos.withinManhattan(center,4,9,4)){
                    if(!grid.stand(q))continue;
                    turn=i;walk(q.immutable(),4,label);return;
                }
            }
        }
        if(eyeGoal!=null&&cross(m,eyeGoal,true))return;
        throw new IllegalStateException(label+"受阻，附近没有可通行的已加载陆地");
    }
    private boolean cross(Minecraft m,BlockPos goal,boolean blocked){
        if(!mode.equals("stronghold")||ticks<waterRetry||goal==null||
            !blocked&&!WaterCrossing.ahead(m,goal))return false;
        routeName=message="寻找渡水路线";move=new WaterCrossing(goal);
        return true;
    }
    private boolean advance(Minecraft m){
        try{
            if(!move.tick(m)){message=routeName+" · "+move.status();return false;}
            move=null;turn=0;misses=0;return true;
        }catch(IllegalStateException ex){
            boolean tunnel=move instanceof Quarry,water=swimming();
            stopMoving(m);
            if(water){
                if(m.player.isInWater())throw ex;
                waterRetry=ticks+480;return false;
            }
            if(tunnel || ++misses>9)throw ex;
            if(radius>=3&&cross(m,eyeGoal==null?destination:eyeGoal,true))return false;
            if(radius==4 && ++turn<9)return false;
            if(destination.distSqr(m.player.blockPosition())>95*95)throw ex;
            move=new Quarry(destination,radius);message="寻找可挖掘的通道";
            return false;
        }
    }
    public boolean tick(Minecraft m){
        if(m.level==null||m.player==null||m.gameMode==null)throw new IllegalStateException("世界已关闭");
        var dim=m.level.dimension();
        var expected=switch(mode){case "nether"->Level.NETHER;case "home","exit"->Level.OVERWORLD;
            case "stronghold"->Level.END;default->null;};
        if(expected!=null&&expected.equals(dim)){cancel(m);message="已完成维度切换";return true;}
        var origin=switch(mode){case "nether","stronghold"->Level.OVERWORLD;
            case "exit"->Level.END;default->Level.NETHER;};
        if(!dim.equals(origin))throw new IllegalStateException("当前维度不适用于 "+mode);
        if(++ticks>160000)throw new IllegalStateException("寻找传送门或要塞超时，请检查地形与物资");
        if(delay>0){delay--;return false;}
        if(equip!=null){if(equip.tick(m))equip=null;return false;}
        if(mode.equals("fortress")){
            for(var b:m.level.getEntitiesOfClass(Blaze.class,m.player.getBoundingBox().inflate(16))){
                if(b.isAlive()&&m.player.distanceToSqr(b)<=256&&m.player.hasLineOfSight(b)){
                    stopMoving(m);message="已发现烈焰人";return true;
                }
            }
        }
        if(mode.equals("stronghold")&&m.player.isInWater()&&!swimming()){
            stopMoving(m);routeName=message="游至安全岸边";
            move=new WaterCrossing(eyeGoal!=null?eyeGoal:frame!=null?frame:m.player.blockPosition());
        }
        if(move!=null){
            if(mode.equals("stronghold")&&!swimming()&&frame==null&&portal==null&&ticks%75==0){
                frame=nearest(m,EMPTY,6,Set.of());
                if(frame==null)portal=nearest(m,END,6,Set.of());
                if(frame!=null||portal!=null){stopMoving(m);eyeGoal=null;return false;}
            }
            if(mode.equals("fortress")&&spawner==null&&ticks%100==0){
                spawner=nearest(m,SPAWNER,6,Set.of());
                if(spawner!=null){stopMoving(m);return false;}
            }
            advance(m);return false;
        }
        if(portal!=null)return enter(m);
        return switch(mode){
            case "nether","home"->nether(m);
            case "fortress"->fortress(m);
            case "stronghold"->stronghold(m);
            case "exit"->exit(m);
            default->throw new IllegalStateException("旅程无效");
        };
    }
    // Identity is the exact bottom edge on the active portal plane. Two parallel
    // portals can share neighbours without ever belonging to one another.
    static BlockPos gateBase(Minecraft m,BlockPos q){
        if(q==null||!m.level.isLoaded(q)||!NETHER.test(m.level.getBlockState(q)))return null;
        var axis=m.level.getBlockState(q).getValue(NetherPortalBlock.AXIS);
        var side=axis==Direction.Axis.X?Direction.WEST:Direction.NORTH;
        for(var d:List.of(Direction.DOWN,side)){
            for(int n=0;n<=21;n++){
                var b=q.relative(d);
                if(!m.level.isLoaded(b))return null;
                var s=m.level.getBlockState(b);
                if(!NETHER.test(s)||s.getValue(NetherPortalBlock.AXIS)!=axis)break;
                if(n==21)return null;
                q=b;
            }
        }
        return q.immutable();
    }
    static BlockPos linkedPortal(Minecraft m,BlockPos at){
        if(at==null||!m.level.isLoaded(at))return null;
        if(NETHER.test(m.level.getBlockState(at)))return at.immutable();
        BlockPos best=null;double nearest=Double.MAX_VALUE;
        for(var q:BlockPos.betweenClosed(at.offset(-2,-2,-2),at.offset(2,3,2))){
            if(!m.level.isLoaded(q)||!NETHER.test(m.level.getBlockState(q)))continue;
            double d=q.distSqr(at);
            if(d<nearest){best=q.immutable();nearest=d;}
        }
        if(best==null)return null;
        var base=gateBase(m,best);
        if(base==null)return null;
        for(var q:BlockPos.betweenClosed(at.offset(-2,-2,-2),at.offset(2,3,2))){
            if(!m.level.isLoaded(q))return null;
            if(NETHER.test(m.level.getBlockState(q))&&!base.equals(gateBase(m,q)))return null;
        }
        return best;
    }
    private int backIndex=-2;
    private List<Journey.Point> frozenReturn;
    private BlockPos lockedGate;
    private boolean nether(Minecraft m){
        if(build!=null){
            if(build.tick(m)){portal=build.result();build=null;}
            else message=build.status();
            return false;
        }
        if(mode.equals("home")&&home!=null){
            var j=Pilot.run==null?null:Pilot.run.j;
            var here=m.player.blockPosition();
            if(j!=null&&!j.netherTrail.isEmpty()&&here.distSqr(home)>64){
                if(frozenReturn==null)frozenReturn=List.copyOf(j.netherTrail);
                var list=frozenReturn;
                if(backIndex==-2){
                    double best=Double.MAX_VALUE;int start=-1;
                    for(int i=list.size()-1;i>=0;i--){
                        double d=list.get(i).pos().distSqr(here);if(d<best){best=d;start=i;}
                    }
                    if(best>48*48)throw new IllegalStateException("已偏离要塞返程路径，请回到记录点附近");
                    backIndex=start;
                }
                while(backIndex>=0&&list.get(backIndex).pos().distSqr(here)<=4)backIndex--;
                if(backIndex>=0){
                    var next=list.get(backIndex).pos();
                    if(next.distSqr(here)>48*48||!Recovery.safe(m,next))throw new IllegalStateException("返程路标有危险或地形变化，请重新核对");
                    walk(next,1,"沿要塞来路返回 · 剩余 "+backIndex);return false;
                }
            }
            var entry=j!=null&&j.netherGate!=null?j.netherGate.pos():home;
            if(entry.distSqr(here)>64){travel(m,entry,3,"沿原路返回地狱门");return false;}
            if(j!=null&&j.netherGate!=null&&!NETHER.test(m.level.getBlockState(entry)))
                throw new IllegalStateException("已登记的返程门被拆除，不改走邻门");
            portal=linkedPortal(m,entry);
            if(portal==null)throw new IllegalStateException("记录的返程门失效或附近有多个入口，已停止");
        }else portal=nearNetherGate(m);
        if(portal==null){
            if(mode.equals("home")){
                if(home!=null&&home.distSqr(m.player.blockPosition())>36){travel(m,home,5,"返回下界入口");return false;}
                if(++wait>40)throw new IllegalStateException("在下界入口附近未找到激活的地狱门");
                delay=4;return false;
            }
            build=new PortalBuild();
        }
        return false;
    }
    private boolean fortress(Minecraft m){
        BlockPos here=m.player.blockPosition();
        if(spawner==null)spawner=nearest(m,SPAWNER,7,Set.of());
        if(spawner!=null){
            if(Pilot.run!=null)Pilot.run.j.fortress(m,spawner);
            if(spawner.distSqr(here)<=144){message="已到达下界要塞刷怪笼附近";return true;}
            travel(m,spawner,8,"接近下界要塞刷怪笼");return false;
        }
        if(landmark!=null&&landmark.distSqr(here)<144){visited.add(landmark);landmark=null;}
        if(landmark==null)landmark=nearest(m,FORT,6,visited);
        if(landmark!=null){travel(m,landmark,7,"沿下界砖寻找要塞");return false;}
        if(++leg>72)throw new IllegalStateException("已搜索多个区域，未发现烈焰人或下界要塞刷怪笼");
        double a=(leg/10)*Math.PI*.5;
        leg(m,a,"探索下界 · 第 "+leg+" 段");
        return false;
    }
    private boolean exit(Minecraft m){
        portal=nearExit(m);
        if(portal!=null)return false;
        var here=m.player.blockPosition();
        if(Math.hypot(here.getX(),here.getZ())>18){
            travel(m,new BlockPos(0,here.getY(),0),10,"返回末地中央");return false;
        }
        if(++wait>200)throw new IllegalStateException("中央返回门尚未激活，请确认末影龙已死亡");
        message="等待末地返回门激活";delay=3;return false;
    }
    private boolean stronghold(Minecraft m){
        if(cast!=null)return followEye(m);
        portal=nearest(m,END,6,Set.of());
        if(portal!=null)return false;
        if(verify){
            var state=m.level.getBlockState(frame);
            if(!FRAMES.test(state)||!state.getValue(EndPortalFrameBlock.HAS_EYE)){
                if(++wait>40)throw new IllegalStateException("末影之眼未能嵌入框架");
                return false;
            }
            verify=false;wait=0;frame=null;visited.clear();
        }
        if(frame==null)frame=nearest(m,EMPTY,6,Set.of());
        if(frame!=null){
            eyeGoal=null;
            if(!EMPTY.test(m.level.getBlockState(frame))){frame=null;delay=4;return false;}
            var hit=trace(m,frame,false);
            if(hit!=null&&m.player.onGround()){
                if(!eyeInHand(m))return false;
                use(m,hit);message="向末地传送门框架嵌入末影之眼";verify=true;delay=5;return false;
            }
            if(frame.distSqr(m.player.blockPosition())<=100){
                BlockPos q=visibleStand(m);
                if(q!=null){visited.add(q);walk(q,0,"绕到传送门框架外侧");return false;}
                if(frame.distSqr(m.player.blockPosition())<=9)
                    throw new IllegalStateException("找不到能安全触及框架的站位");
            }
            travel(m,frame,3,"前往地下末地传送门房间");return false;
        }
        BlockPos here=m.player.blockPosition();
        if(eyeGoal!=null&&flat(here,eyeGoal)>10){
            double a=Math.atan2(eyeGoal.getZ()-here.getZ(),eyeGoal.getX()-here.getX());
            leg(m,a,"循末影之眼方向寻路");return false;
        }
        if(Workshop.count(m,"ender_eye")<=12)throw new IllegalStateException("为激活末地传送门保留 12 颗末影之眼，需额外补充寻路用眼");
        if(!eyeInHand(m)||!m.player.onGround())return false;
        oldEyes.clear();
        for(var e:m.level.getEntitiesOfClass(EyeOfEnder.class,m.player.getBoundingBox().inflate(32)))oldEyes.add(e.getId());
        cast=m.player.position();eyeAge=0;flight=null;eyeId=-1;eyeGoal=null;
        m.player.setXRot(-30);
        if(!m.gameMode.useItem(m.player,InteractionHand.MAIN_HAND).consumesAction())
            throw new IllegalStateException("无法投掷末影之眼，请检查物品冷却和当前维度");
        m.player.swing(InteractionHand.MAIN_HAND);throwsMade++;
        message="投掷并追踪第 "+throwsMade+" 颗末影之眼";return false;
    }
    /** Search from the player, not from the frame. The nearest empty cell can be inside
     * an inaccessible ring, directly above the lava under a natural portal. */
    private BlockPos visibleStand(Minecraft m){
        var terrain=new Navigator.Terrain(m.level);
        var start=m.player.blockPosition();
        var queue=new ArrayDeque<BlockPos>();
        var seen=new HashSet<BlockPos>();
        queue.add(start);seen.add(start);
        while(!queue.isEmpty()&&seen.size()<700){
            var q=queue.remove();
            if(!q.equals(start)&&!visited.contains(q)&&q.distSqr(frame)<25&&seesFrame(m,q))return q;
            for(var d:Direction.Plane.HORIZONTAL){
                var b=q.relative(d);
                if(!terrain.stand(b)){
                    if(terrain.stand(b.above()))b=b.above();
                    else if(terrain.stand(b.below()))b=b.below();
                    else continue;
                }
                if(b.distSqr(frame)>144||!terrain.transition(q,b)||!seen.add(b))continue;
                queue.add(b);
            }
        }
        return null;
    }
    private boolean seesFrame(Minecraft m,BlockPos feet){
        Vec3 eye=Vec3.atBottomCenterOf(feet).add(0,1.62,0),end=Vec3.atCenterOf(frame);
        if(eye.distanceTo(end)>m.player.blockInteractionRange()-.15)return false;
        var hit=m.level.clip(new ClipContext(eye,end,ClipContext.Block.OUTLINE,ClipContext.Fluid.NONE,m.player));
        return hit.getType()==HitResult.Type.BLOCK&&hit.getBlockPos().equals(frame);
    }
    private boolean eyeInHand(Minecraft m){
        if(item(m.player.getMainHandItem()).equals("ender_eye"))return true;
        if(Workshop.count(m,"ender_eye")==0)throw new IllegalStateException("没有末影之眼，需补充烈焰粉和末影珍珠");
        equip=Workshop.equip("ender_eye",7);return false;
    }
    private boolean followEye(Minecraft m){
        ++eyeAge;
        for(var eye:m.level.getEntitiesOfClass(EyeOfEnder.class,m.player.getBoundingBox().inflate(25))){
            if(oldEyes.contains(eye.getId())||eyeId!=-1&&eyeId!=eye.getId())continue;
            eyeId=eye.getId();flight=eye.position().subtract(cast);break;
        }
        if(eyeAge<35&&(flight==null||flight.horizontalDistance()<7))return false;
        if(flight==null||flight.horizontalDistance()<.5){
            if(eyeAge<80)return false;
            throw new IllegalStateException("未观测到末影之眼的有效飞行轨迹");
        }
        double a=Math.atan2(flight.z,flight.x);
        if(Double.isFinite(heading)&&Math.cos(a-heading)<0&&flight.y>=0){
            if(!Double.isFinite(uncertain)){
                uncertain=a;cast=null;eyeGoal=null;delay=40;message="末影之眼方向相反，原地复测";return false;
            }
            if(Math.cos(a-uncertain)<.85)throw new IllegalStateException("末影之眼两次方向不一致，已停止远行");
            eyeRange=Math.max(48,eyeRange/3);
        }
        uncertain=Double.NaN;
        heading=a;
        if(flight.y<0)eyeRange=48;
        eyeGoal=BlockPos.containing(cast.x+eyeRange*Math.cos(a),cast.y,cast.z+eyeRange*Math.sin(a));
        cast=null;message="已测得要塞方向";return false;
    }
    private boolean enter(Minecraft m){
        var p=m.player;
        boolean vertical=mode.equals("nether")||mode.equals("home");
        if(!m.level.isLoaded(portal)){
            travel(m,portal,7,"返回已发现的传送门");return false;
        }
        var gate=vertical?NETHER:END;
        if(!gate.test(m.level.getBlockState(portal))){
            if(vertical&&lockedGate!=null)throw new IllegalStateException("锁定的传送门已失效");
            portal=approach=null;entering=false;release(m);return false;
        }
        if(vertical){
            var base=gateBase(m,portal);
            if(base==null||lockedGate!=null&&!lockedGate.equals(base))throw new IllegalStateException("传送门平面改变或未加载，已停止");
            lockedGate=base;
            if(Atlas.forbidden(portal))throw new IllegalStateException("指定传送门在禁区");
        }
        if(vertical)while(portal.getY()>m.level.getMinY()&&NETHER.test(m.level.getBlockState(portal.below())))portal=portal.below();
        if(!entering&&portal.distSqr(p.blockPosition())>144){
            travel(m,portal,7,"接近已激活的传送门");return false;
        }
        if(!entering&&vertical&&NETHER.test(m.level.getBlockState(p.blockPosition()))&&!p.isOnPortalCooldown()){
            if(!lockedGate.equals(gateBase(m,p.blockPosition())))throw new IllegalStateException("进入了其他传送门，请核实位置");
            portal=p.blockPosition();entering=true;
            if(Pilot.run!=null)Pilot.run.j.enter(m.level.dimension().identifier().toString(),portal);
        }
        if(!entering&&approach==null)chooseEntry(m,vertical);
        if(!entering&&stairs!=null&&!p.blockPosition().equals(approach)){
            if(!climbing&&!p.blockPosition().equals(stairs)){walk(stairs,0,"前往末地门房石阶");return false;}
            if(++manualTicks>100||p.isInLava()||p.fallDistance>1.25)
                throw new IllegalStateException("通往末地门的石阶受阻");
            double x=approach.getX()+.5-p.getX(),z=approach.getZ()+.5-p.getZ();
            p.setYRot((float)Math.toDegrees(Math.atan2(-x,z)));
            m.options.keyUp.setDown(true);m.options.keyJump.setDown(false);
            pressing=climbing=true;message="沿石阶登上末地门平台";return false;
        }
        if(!entering){
            if(!p.blockPosition().equals(approach)){walk(approach,0,"前往门外的安全落脚点");return false;}
            if(vertical&&p.isOnPortalCooldown()){
                if(++wait>500)throw new IllegalStateException("地狱门传送冷却未解除");
                message="等待地狱门冷却";return false;
            }
            entering=true;
            if(Pilot.run!=null)Pilot.run.j.enter(m.level.dimension().identifier().toString(),portal);
        }
        if(++manualTicks>240)throw new IllegalStateException("传送未生效，请检查入口是否有障碍");
        double dx=portal.getX()+.5-p.getX(),dz=portal.getZ()+.5-p.getZ();
        double dist=Math.hypot(dx,dz);
        if(dist<.32||(vertical&&NETHER.test(m.level.getBlockState(p.blockPosition()))&&dist<.48)){
            release(m);message="等待维度切换";return false;
        }
        if(p.isInLava()||p.fallDistance>2||dist>3.5)throw new IllegalStateException("传送门入口地形有变化");
        p.setYRot((float)Math.toDegrees(Math.atan2(-dx,dz)));
        double along=(p.getDeltaMovement().x*dx+p.getDeltaMovement().z*dz)/dist;
        m.options.keyUp.setDown(dist>.13+Math.max(along,0)*(p.onGround()?1.8:3.4));
        m.options.keyJump.setDown(p.onGround()&&p.getY()<portal.getY()+(vertical?0:.8)-.01);
        pressing=true;message="走入传送门";return false;
    }
    private void chooseEntry(Minecraft m,boolean vertical){
        var grid=new Navigator.Terrain(m.level);
        BlockPos here=m.player.blockPosition(),chosen=null;
        double best=Double.MAX_VALUE;
        for(var raw:BlockPos.withinManhattan(portal,4,0,4)){
            BlockPos q=raw.immutable();
            var state=m.level.getBlockState(q);
            if(!(vertical?NETHER:END).test(state)||Atlas.forbidden(q))continue;
            if(vertical&&!lockedGate.equals(gateBase(m,q)))continue;
            for(var d:Direction.Plane.HORIZONTAL){
                if(vertical&&state.getValue(NetherPortalBlock.AXIS)==d.getAxis())continue;
                var edge=q.relative(d);
                var block=m.level.getBlockState(edge);
                boolean rim=!vertical&&(FRAMES.test(block)||block.is(Blocks.BEDROCK));
                if(rim&&(!grid.open(edge.above())||!grid.open(edge.above(2))))continue;
                for(int dy:new int[]{0,-1,1}){
                    if(rim&&dy<0)continue;
                    BlockPos stop=q.relative(d,rim?2:1).above(dy);
                    if(!grid.stand(stop)||NETHER.test(m.level.getBlockState(stop)))continue;
                    if(dy<=0&&!grid.open(stop.above(2)))continue;
                    BlockPos foot=mode.equals("stronghold")&&rim&&dy==1?stairFoot(m,stop,d):null;
                    double score=here.distSqr(stop)+(rim?1:0)-(foot!=null&&here.getY()<stop.getY()?256:0);
                    if(score<best){best=score;chosen=q;approach=stop;stairs=foot;}
                }
            }
        }
        if(chosen==null)throw new IllegalStateException("传送门附近没有安全的步行入口");
        portal=chosen;
    }
    /** The generated portal room has two clear stair lanes flanking a silverfish spawner. */
    private static BlockPos stairFoot(Minecraft m,BlockPos top,Direction outward){
        var grid=new Navigator.Terrain(m.level);
        for(int i=1;i<=3;i++){
            var q=top.relative(outward,i).below(i);
            var s=m.level.getBlockState(q);
            if(!s.is(Blocks.STONE_BRICK_STAIRS)||s.getValue(StairBlock.FACING)!=outward.getOpposite()
                ||!grid.open(q.above())||!grid.open(q.above(2)))return null;
        }
        BlockPos feet=top.relative(outward,4).below(3);
        return grid.stand(feet)?feet:null;
    }
}
