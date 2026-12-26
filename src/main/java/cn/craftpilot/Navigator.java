package cn.craftpilot;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

import java.util.*;

/**
 * Short-range foot navigation. A node is the block containing the player's feet.
 * All level access and key changes are confined to the client tick thread.
 */
final class Navigator implements RunStep {
    private static final Direction[] DIRECTIONS = {
        Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST
    };
    private static final int MAX_NODES = 8192, MAX_TICKS = 2400, MAX_REPLANS = 4;
    private final BlockPos destination;
    private final double radius;
    private final Set<Edge> blocked = new HashSet<>();
    private final Deque<BlockPos> route = new ArrayDeque<>();
    private Search search;
    private ClientLevel world;
    private BlockPos from;
    private int ticks, replans, legTicks, settled, airborne, jumpAge = 20;
    private boolean forward, jumping;
    private SprintLine straight;
    private boolean checkedLine;
    private CheesecakeWalk remote;
    private boolean tried,localRoute;
    // Follow a short, already checked route. Never start a second search or an external process.
    static Navigator localRoute(Minecraft m,List<BlockPos> path){
        var nav=new Navigator(path.getLast(),0);
        nav.localRoute=true;nav.from=m.player.blockPosition();
        nav.route.addAll(path);
        if(distanceXZ(m.player.getX(),m.player.getZ(),nav.from)>.19)nav.route.addFirst(nav.from);
        return nav;
    }
    static boolean enhanced(){
        return net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("cheesecake");
    }
    private void releaseEngine(Minecraft m){
        if(straight!=null){straight.stop(m);straight=null;}
        if(remote==null)return;
        var old=remote;remote=null;
        old.close();
    }
    private String message = "正在检查落脚点";

    Navigator(BlockPos destination, double radius) {
        if (destination == null || !Double.isFinite(radius) || radius < 0 || radius > 64)
            throw new IllegalArgumentException("无效的移动目标或距离");
        this.destination = destination.immutable();
        this.radius = radius;
    }

    public String status() { return message; }

    public void cancel(Minecraft m) {
        releaseEngine(m);
        keys(m, false, false);
        route.clear();
        search = null;
        from = null;
    }

    private void keys(Minecraft m, boolean walk, boolean jump) {
        if (walk || forward) m.options.keyUp.setDown(walk);
        if (jump || jumping) m.options.keyJump.setDown(jump);
        forward = walk;
        jumping = jump;
    }

    private boolean fail(Minecraft m, String why) {
        cancel(m);
        message = why;
        throw new IllegalStateException(why);
    }

    private boolean replan(Minecraft m, boolean stalled) {
        if(localRoute)return fail(m,"短路受阻");
        if (stalled && from != null && !route.isEmpty() && !from.equals(route.peek()))
            blocked.add(new Edge(from, route.peek()));
        cancel(m);
        settled = legTicks = 0;
        if (++replans > MAX_REPLANS) return fail(m, "道路多次受阻，已停止寻路");
        message = "道路受阻，正在重新寻路 " + replans + "/" + MAX_REPLANS;
        return false;
    }

    public boolean tick(Minecraft m) {
        if (m.level == null || m.player == null || (world != null && m.level != world))
            return fail(m,"世界已切换，停止寻路");
        world = m.level;
        var p = m.player;
        if (++ticks > MAX_TICKS) return fail(m,"寻路超时，请靠近目标后重试");
        if (!p.isAlive() || p.isPassenger() || p.getAbilities().flying || p.isInWater()
                || p.isInLava() || p.isOnFire() || p.isSpectator())
            return fail(m,"请在安全地面上步行寻路");
        BlockPos here = p.blockPosition();
        if (p.onGround()) airborne = 0;
        else if (++airborne > 28 || p.fallDistance > (remote==null?1.6:2.2))
            return fail(m,"脚下落差异常，停止寻路");
        jumpAge++;

        Terrain grid = new Terrain(world);
        if (p.onGround() && here.distSqr(destination) <= radius * radius && grid.stand(here)
                && (!localRoute||distanceXZ(p.getX(),p.getZ(),here)<=.19)) {
            releaseEngine(m);
            keys(m, false, false);
            message = "正在停步";
            if (p.getDeltaMovement().horizontalDistance() < 0.04) settled++;
            else settled = 0;
            if (settled >= 2) {
                cancel(m);
                message = "已抵达目标";
                return true;
            }
            return false;
        }
        settled = 0;

        // Keep precise short approaches and the final stop under local control.
        if(straight!=null){
            if(straight.advance(m,grid)){message=straight.status();return false;}
            releaseEngine(m);
            return false;
        }
        if(remote!=null){
            if(remote.running(here,SprintLine.canRun(m) && here.distSqr(destination)>Math.pow(radius+3,2))){
                message="Cheesecake 寻路 · 距目标约 "+Math.round(Math.sqrt(here.distSqr(destination)))+" 格";
                return false;
            }
            releaseEngine(m);
            message="外部路线受阻，改用本地寻路";
            return false;
        }

        if (route.isEmpty()) {
            if(localRoute)return fail(m,"短路线已变化");
            keys(m, false, false);
            if (!p.onGround() || p.getDeltaMovement().horizontalDistance() > 0.06) return false;
            if (!grid.stand(here)) return fail(m,"起点不是安全的完整地面");
            if (here.distSqr(destination) > (96+radius)*(96+radius))
                return fail(m,"目标太远，请分段前往（每段最多 96 格）");
            if (radius == 0 && !grid.stand(destination))
                return fail(m,"目标未加载、被占用或没有安全落脚点");
            if(!checkedLine && !tried && search==null && here.getY()==destination.getY()
                && here.distSqr(destination)>=Math.pow(5+radius,2) && !p.isCreative() && Sense.solo(m)){
                checkedLine=true;
                if(SprintLine.clear(grid,p.getX(),p.getZ(),destination,Double.MAX_VALUE,false)){
                    straight=new SprintLine(destination,radius);
                    message="前方平坦，准备直行";
                    return false;
                }
            }
            if(!tried && here.distSqr(destination)>=36 && !p.isCreative() && Sense.solo(m) && enhanced()){
                tried=true;
                try{
                    remote=new CheesecakeWalk(destination,radius);
                    remote.start(SprintLine.canRun(m));
                    message="Cheesecake 正在规划路线";
                    return false;
                }catch(LinkageError incompatible){
                    releaseEngine(m);
                    Pilot.LOG.warning("Cheesecake API 不兼容，使用本地寻路");
                }catch(RuntimeException failure){
                    releaseEngine(m);
                    throw failure;
                }
            }
            if (search == null || !search.start.equals(here))
                search = new Search(here, destination, radius, blocked);
            message = "正在寻找安全路线 · 已检查 " + search.visited + " 格";
            var path = search.step(grid, 160);
            if (path == null) return false;
            if (path.isEmpty()) return fail(m,"在已加载地形内没有找到安全步行路线");
            search = null;
            from = here;
            route.addAll(path);
            // Starting near a corner can cut across a blocked diagonal.
            if (distanceXZ(p.getX(), p.getZ(), here) > .19) route.addFirst(here);
            legTicks = 0;
        }

        BlockPos next = route.peek();
        if (!grid.stand(next) || !grid.transition(from,next)) return replan(m,false);
        if (++legTicks > 48 || here.distSqr(next)>9) return replan(m,true);
        double dx = next.getX()+.5-p.getX(), dz = next.getZ()+.5-p.getZ();
        double dist = Math.hypot(dx,dz);
        var velocity = p.getDeltaMovement();
        double speed = velocity.horizontalDistance();
        if (p.onGround() && here.equals(next) && dist <= .19 && speed < .055) {
            keys(m,false,false);
            from = route.remove();
            legTicks = 0;
            return false;
        }

        // Coast to the centre before turning. Jump only on an upwards edge;
        // repeated jump taps in creative mode can toggle flight.
        boolean up = next.getY() > from.getY() && p.getY() < next.getY()-.01;
        boolean jump = up && p.onGround() && jumpAge >= 12;
        if (jump) jumpAge = 0;
        double along = (velocity.x*dx+velocity.z*dz)/Math.max(.001,dist);
        boolean walk;
        if (p.onGround()) {
            walk = up || dist > .12 + Math.max(0,along) * 1.8;
        } else {
            walk = dist > .12 + Math.max(0,along) * 3.3;
        }
        if (walk && dist > .01) p.setYRot((float)Math.toDegrees(Math.atan2(-dx,dz)));
        keys(m,walk,jump);
        message = "步行中 · 剩余 " + route.size() + " 格" + (replans>0 ? " · 已改道 "+replans+" 次" : "");
        return false;
    }

    private static double distanceXZ(double x,double z,BlockPos pos) {
        return Math.hypot(pos.getX()+.5-x,pos.getZ()+.5-z);
    }

    interface Grid {
        boolean stand(BlockPos pos);
        boolean open(BlockPos pos);

        default boolean transition(BlockPos a,BlockPos b) {
            int dy=b.getY()-a.getY();
            // Jump peak is a little higher than one full block.
            if (dy==1) return open(a.above(2)) && open(a.above(3)) && open(b.above(2));
            if (dy==-1) return open(b.above(2));
            return dy==0;
        }
    }

    record Terrain(ClientLevel world) implements Grid {
        private static final Set<Block> AVOID = Set.of(
            Blocks.MAGMA_BLOCK, Blocks.CACTUS, Blocks.CAMPFIRE, Blocks.SOUL_CAMPFIRE,
            Blocks.ICE, Blocks.BLUE_ICE, Blocks.PACKED_ICE, Blocks.FROSTED_ICE,
            Blocks.HONEY_BLOCK, Blocks.SLIME_BLOCK, Blocks.POWDER_SNOW, Blocks.SOUL_SAND);
        @Override public boolean open(BlockPos q) {
            if (!world.isInWorldBounds(q) || !world.isLoaded(q)) return false;
            var state=world.getBlockState(q);
            if(state.isAir()||state.is(Blocks.NETHER_PORTAL))return true;
            return state.getFluidState().isEmpty()&&!state.hasBlockEntity()&&!AVOID.contains(state.getBlock())
                &&!state.is(Blocks.FIRE)&&!state.is(Blocks.SOUL_FIRE)&&!state.is(Blocks.WITHER_ROSE)
                &&!state.is(Blocks.SWEET_BERRY_BUSH)&&!state.is(Blocks.COBWEB)&&!state.is(Blocks.END_PORTAL)
                &&!state.is(Blocks.END_GATEWAY)&&!state.is(Blocks.TRIPWIRE)&&!state.is(Blocks.POINTED_DRIPSTONE)
                &&state.getCollisionShape(world,q).isEmpty();
        }
        @Override public boolean stand(BlockPos q) {
            if (!world.getWorldBorder().isWithinBounds(q) || !open(q) || !open(q.above())) return false;
            var floor=q.below();
            var state=world.getBlockState(floor);
            return !AVOID.contains(state.getBlock()) && state.getFluidState().isEmpty()
                && state.isCollisionShapeFullBlock(world,floor);
        }
    }

    record Edge(BlockPos from,BlockPos to) {}
    private record Node(BlockPos pos,int cost,double score,Node parent) {}

    /** Incremental A* with no diagonal corner clipping. null = more work, empty = exhausted. */
    static final class Search {
        final BlockPos start,goal;
        final double radius;
        final Set<Edge> blocked;
        final PriorityQueue<Node> open=new PriorityQueue<>(Comparator.comparingDouble(Node::score)
            .thenComparingInt(n->-n.cost()));
        final Map<BlockPos,Integer> best=new HashMap<>();
        int visited;

        Search(BlockPos start,BlockPos goal,double radius,Set<Edge> blocked) {
            this.start=start;this.goal=goal;this.radius=radius;this.blocked=blocked;
            offer(start,0,null);
        }

        private void offer(BlockPos q,int g,Node prev) {
            if (best.getOrDefault(q,Integer.MAX_VALUE) <= g) return;
            best.put(q,g);
            double h=Math.abs((double)goal.getX()-q.getX())+Math.abs((double)goal.getZ()-q.getZ());
            h=Math.max(0,h-radius*Math.sqrt(2));
            open.add(new Node(q,g,g+h*10,prev));
        }

        List<BlockPos> step(Grid grid,int budget) {
            return step(grid,budget,a->a.distSqr(goal)<=radius*radius);
        }
        List<BlockPos> step(Grid grid,int budget,java.util.function.Predicate<BlockPos> reached) {
            while (!open.isEmpty() && visited < MAX_NODES) {
                if (budget-- <= 0) return null;
                var node=open.remove();
                BlockPos a=node.pos;
                if (node.cost!=best.get(a)) continue;
                visited++;
                if (reached.test(a)) {
                    var path=new ArrayList<BlockPos>();
                    for (var n=node;n.parent!=null;n=n.parent) path.add(n.pos);
                    Collections.reverse(path);
                    return path;
                }
                for (var dir:DIRECTIONS) {
                    BlockPos b=a.relative(dir);
                    if (!grid.stand(b)) {
                        if (grid.stand(b.above())) b=b.above();
                        else if (grid.stand(b.below())) b=b.below();
                        else continue;
                    }
                    if (!grid.transition(a,b) || blocked.contains(new Edge(a,b))) continue;
                    int dy=b.getY()-a.getY();
                    offer(b,node.cost+(dy==0?10:dy>0?21:15),node);
                }
            }
            return List.of();
        }
    }
}
