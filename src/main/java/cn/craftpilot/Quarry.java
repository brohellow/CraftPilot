package cn.craftpilot;

import java.util.*;
import java.nio.file.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.*;
import static cn.craftpilot.SurvivalHands.*;

/**
 * Incrementally plans a walkable tunnel through loaded client terrain.
 * A mined route keeps all previously used footings intact. Each edge must also
 * work in reverse, including the four air blocks needed for an uphill jump.
 */
final class Quarry implements RunStep {
    private static final Map<String,Set<Block>> TARGETS=Map.ofEntries(
        Map.entry("cobblestone",Set.of(Blocks.STONE)),
        Map.entry("stone_material",Set.of(Blocks.STONE,Blocks.DEEPSLATE,Blocks.BLACKSTONE)),
        Map.entry("raw_iron",Set.of(Blocks.IRON_ORE,Blocks.DEEPSLATE_IRON_ORE)),
        Map.entry("raw_copper",Set.of(Blocks.COPPER_ORE,Blocks.DEEPSLATE_COPPER_ORE)),
        Map.entry("redstone",Set.of(Blocks.REDSTONE_ORE,Blocks.DEEPSLATE_REDSTONE_ORE)),
        Map.entry("lapis_lazuli",Set.of(Blocks.LAPIS_ORE,Blocks.DEEPSLATE_LAPIS_ORE)),
        Map.entry("emerald",Set.of(Blocks.EMERALD_ORE,Blocks.DEEPSLATE_EMERALD_ORE)),
        Map.entry("raw_gold",Set.of(Blocks.GOLD_ORE,Blocks.DEEPSLATE_GOLD_ORE)),
        Map.entry("coal",Set.of(Blocks.COAL_ORE,Blocks.DEEPSLATE_COAL_ORE)),
        Map.entry("flint",Set.of(Blocks.GRAVEL)),Map.entry("gravel",Set.of(Blocks.GRAVEL)),
        Map.entry("diamond",Set.of(Blocks.DIAMOND_ORE,Blocks.DEEPSLATE_DIAMOND_ORE)),
        Map.entry("obsidian",Set.of(Blocks.OBSIDIAN)));
    static boolean supports(String id){return TARGETS.containsKey(id);}
    private static final Set<Block> NATURAL=Set.of(Blocks.DIRT,Blocks.GRASS_BLOCK,Blocks.COARSE_DIRT,
        Blocks.ROOTED_DIRT,Blocks.PODZOL,Blocks.MYCELIUM,Blocks.STONE,Blocks.DEEPSLATE,Blocks.BLACKSTONE,
        Blocks.ANDESITE,Blocks.DIORITE,Blocks.GRANITE,Blocks.TUFF,Blocks.CLAY,Blocks.CALCITE,Blocks.NETHERRACK,
        Blocks.GRAVEL,Blocks.SAND,Blocks.RED_SAND,Blocks.SANDSTONE,Blocks.RED_SANDSTONE,
        Blocks.COAL_ORE,Blocks.DEEPSLATE_COAL_ORE,Blocks.IRON_ORE,Blocks.DEEPSLATE_IRON_ORE,
        Blocks.COPPER_ORE,Blocks.DEEPSLATE_COPPER_ORE,Blocks.DRIPSTONE_BLOCK);
    private static final Set<Block> STRONGHOLD=Set.of(Blocks.STONE_BRICKS,Blocks.MOSSY_STONE_BRICKS,
        Blocks.CRACKED_STONE_BRICKS,Blocks.IRON_BARS,Blocks.COBBLESTONE);
    private static final Set<Block> UNDERGROWTH=Set.of(Blocks.SHORT_GRASS,Blocks.TALL_GRASS,Blocks.FERN,Blocks.LARGE_FERN);
    private static final Direction[] DIR={Direction.NORTH,Direction.EAST,Direction.SOUTH,Direction.WEST};
    private static final int[] HEIGHT={0,-1,1};
    private final String id;
    private final int amount;
    private final Set<Block> targets;
    private final BlockPos destination;
    private final double radius;
    private final Set<BlockPos> skipped=new HashSet<>(),supports=new HashSet<>();
    private final Set<Navigator.Edge> forbidden=new HashSet<>();
    private final Deque<BlockPos> route=new ArrayDeque<>(),trail=new ArrayDeque<>();
    private final MineLight lamps=new MineLight();
    private BlockPos behind;
    private boolean carriedLight;
    private final Deque<BlockPos> outbound=new ArrayDeque<>();
    private String supplyReason="";
    private RunStep refill;
    private Quarry resumed;
    private int refillCount,refillSteps;
    private boolean atDepot;
    public boolean ownsScreen(Minecraft m){return resumed!=null?resumed.ownsScreen(m):refill!=null&&refill.ownsScreen(m);}
    private boolean supply(Minecraft m){
        if(!Control.cfg.mineSupply||!m.player.onGround()||Combat.threat(m)||!m.player.blockPosition().equals(camp))throw new IllegalStateException("矿口补给环境改变");
        if(refill!=null){
            message=refill.status();
            if(refill.tick(m)){refill.cancel(m);refill=null;}
            return false;
        }
        if(++refillSteps>10)throw new IllegalStateException("补给超出批次，保留矿道记录");
        if(m.player.getInventory().getFreeSlot()<0)throw new IllegalStateException("矿口背包已满，未擅自存入或丢弃物品");
        if(m.player.getFoodData().getFoodLevel()<=10&&Combat.canEat(m)){refill=new Combat("eat",1);return false;}
        String need=null;int n=1;
        if(Workshop.usable(m,"torch")<4){need="torch";n=4-Workshop.usable(m,"torch");}
        else if(m.player.getFoodData().getFoodLevel()<=10)need="bread";
        else if(tool(m,targets.iterator().next().defaultBlockState())==null)need=id.equals("obsidian")?"diamond_pickaxe":"iron_pickaxe";
        if(need!=null){
            var box=Atlas.at(m,"补给箱");
            if(!m.level.isLoaded(box)||box.distSqr(camp)>16||Atlas.forbidden(box)||!Set.of(Blocks.BARREL,Blocks.CHEST).contains(m.level.getBlockState(box).getBlock())||trace(m,box,false)==null)
                throw new IllegalStateException("请登记矿口四格内可见的补给箱或木桶");
            refill=new Storage(need,n,false).at(box);message="补给 "+need+" ×"+n;return false;
        }
        resumed=new Quarry(id,amount);resumed.refillCount=refillCount+1;
        atDepot=false;message="补给完成，复核原矿道";return false;
    }
    private Path restockPath(){return checkpoint.resolveSibling(checkpoint.getFileName()+"."+id+".restock");}
    private void markRestock(String reason){
        if(checkpoint==null||limited||destination!=null||trail.size()<2)return;
        supplyReason=reason;outbound.clear();
        save(restockPath(),new ReturnPath(id,amount,dimension,trail.stream().map(Journey.Point::new).toList()));
    }
    private void reloadRoute(Minecraft m){
        if(limited||checkpoint==null||Workshop.count(m,id)>=amount||m.player.getFoodData().getFoodLevel()<=8||m.player.getInventory().getFreeSlot()<0||Workshop.usable(m,"torch")<4)return;
        var file=restockPath();
        var r=SAVED.computeIfAbsent(file,f->{
            try{if(Files.isRegularFile(f)&&Files.size(f)<128000)return Optional.ofNullable(Journal.JSON.fromJson(Files.readString(f),ReturnPath.class));}
            catch(Exception ignored){}return Optional.empty();
        }).orElse(null);
        if(r==null||!id.equals(r.item)||!dimension.equals(r.dimension)||r.amount!=amount||r.route==null||r.route.size()<2||r.route.size()>530 )return;
        if(r.route.stream().anyMatch(Objects::isNull))throw new IllegalStateException("矿道记录不完整");
        int resume=-1;
        for(int i=0;i<r.route.size();i++)if(camp.equals(r.route.get(i).pos()))resume=i;
        if(resume<0){
            if(camp.distSqr(r.route.getFirst().pos())>9||!Recovery.safe(m,r.route.getFirst().pos()))return;
            resume=0;
        }
        if(resume>0){
            trail.clear();camp=r.route.getFirst().pos();
            for(int i=0;i<=resume;i++){
                var node=r.route.get(i).pos();
                if(!m.level.isInWorldBounds(node)||!m.level.getWorldBorder().isWithinBounds(node)||Atlas.forbidden(node)||
                    i>0&&node.distSqr(r.route.get(i-1).pos())>9)throw new IllegalStateException("返回矿道记录不安全");
                remember(node);
            }
        }
        BlockPos prev=m.player.blockPosition();
        for(var point:r.route.subList(resume,r.route.size())){
            var q=point.pos();
            if(!m.level.isInWorldBounds(q)||!m.level.getWorldBorder().isWithinBounds(q)||prev.distSqr(q)>9||Atlas.forbidden(q)){outbound.clear();throw new IllegalStateException("矿道路线已越界，请核对检查点");}
            if(!q.equals(prev))outbound.addLast(q);prev=q;
        }
    }
    private boolean followRestock(Minecraft m){
        while(!outbound.isEmpty()&&m.player.blockPosition().equals(outbound.peekFirst()))outbound.removeFirst();
        if(outbound.isEmpty()){save(restockPath(),null);return false;}
        var next=outbound.peekFirst();
        if(m.player.blockPosition().distSqr(next)>9||!Recovery.safe(m,next)||!forbidden.isEmpty()){
            outbound.clear();throw new IllegalStateException("旧矿道已变化，停在最近安全节点，请核对路线");
        }
        message="补给后沿已核实矿道返回 · 剩余 "+outbound.size();walk(next);return true;
    }
    private Navigator nav;
    private DropPickup collecting;
    private Workshop equip;
    private PoolCaster caster;
    private Search search;
    private BlockPos camp,dig,vein,placed,walking,drop,remoteVein;
    private Block original;
    private int ticks,digTicks,delay,steps,wait,retry,refresh,failures,placedCount,returnStride=14;
    private boolean returning,closed,toolsExhausted,limited;
    static boolean hasPick(Minecraft m){return tool(m,Blocks.STONE.defaultBlockState())!=null;}
    private boolean localCoal;
    static Quarry supplyCoal(){
        var q=new Quarry("coal",1);q.localCoal=true;return q;
    }
    static Quarry supply(int count){
        var q=new Quarry("stone_material",count);q.limited=true;return q;
    }
    private static Path supplyPath(Minecraft m){
        return Journal.project(Journal.world(m)).resolve("supply-return.json");
    }
    static Quarry supplyReturn(Minecraft m){
        var q=pendingReturn(m,supplyPath(m));
        if(q!=null)q.limited=true;
        return q;
    }
    private Path checkpoint;
    private String dimension;
    private static final Map<Path,Optional<ReturnPath>> SAVED=new HashMap<>();
    private record ReturnPath(String item,int amount,String dimension,List<Journey.Point> route) {}
    private String message="检查采矿工具";

    Quarry(String id,int amount) {
        this.id=id.replaceFirst("^minecraft:","");
        this.amount=amount;
        this.targets=TARGETS.get(this.id);
        if(targets==null || amount<1 || amount>256)throw new IllegalStateException("不支持的采矿目标或数量 "+id);
        destination=null;radius=0;
    }
    /** Dig and walk to a destination, without returning to the start. */
    Quarry(BlockPos destination,double radius) {
        if(destination==null || !Double.isFinite(radius) || radius<0 || radius>32)
            throw new IllegalStateException("掘进终点无效");
        this.destination=destination.immutable();this.radius=radius;
        id="";amount=0;targets=Set.of();
    }
    public String status(){return resumed!=null?resumed.status():message;}
    public boolean mining(){return resumed!=null?resumed.mining():digTicks>0;}
    public void cancel(Minecraft m) {
        if(refill!=null)refill.cancel(m);
        if(resumed!=null)resumed.cancel(m);
        lamps.cancel(m);
        if(collecting!=null)collecting.cancel(m);
        if(nav!=null)nav.cancel(m);
        if(equip!=null)equip.cancel(m);
        if(caster!=null)caster.cancel(m);
        stopDig(m);
        if(!closed && checkpoint!=null && trail.size()>1)saveTrail();
        closed=true;
    }
    private static Path path(Minecraft m) {
        Path journey=Journey.path(m);
        return journey.resolveSibling(journey.getFileName().toString().replace(".json",".quarry.json"));
    }
    private static void save(Path file,ReturnPath data) {
        SAVED.put(file,Optional.ofNullable(data));
        Journal.save(file,data==null?new ReturnPath("",0,"",List.of()):data);
    }
    private void saveTrail() {
        if(checkpoint==null || trail.size()<2)return;
        save(checkpoint,new ReturnPath(id,amount,dimension,trail.stream().map(Journey.Point::new).toList()));
    }
    /** Interrupted hauls only ever resume by walking home. No saved block is a new mining instruction. */
    static Quarry pendingReturn(Minecraft m) {
        if(m.level==null || m.player==null || !Sense.solo(m))return null;
        return pendingReturn(m,path(m));
    }
    private static Quarry pendingReturn(Minecraft m,Path file){
        ReturnPath data=SAVED.computeIfAbsent(file,f->{
            try {
                if(Files.isRegularFile(f) && Files.size(f)<128000)
                    return Optional.ofNullable(Journal.JSON.fromJson(Files.readString(f),ReturnPath.class));
            }catch(Exception ignored){}
            return Optional.empty();
        }).orElse(null);
        if(data==null || data.item==null || !TARGETS.containsKey(data.item) || data.amount<1 || data.amount>256
            || data.route==null || data.route.size()<2 || data.route.size()>530
            || !m.level.dimension().identifier().toString().equals(data.dimension))return null;
        Quarry q=new Quarry(data.item,data.amount);
        for(var step:data.route) {
            if(step==null)return null;
            var foot=step.pos();
            if(!m.level.isInWorldBounds(foot) || !m.level.getWorldBorder().isWithinBounds(foot))return null;
            var prev=q.trail.peekLast();
            if(prev!=null && foot.distSqr(prev)>9)return null;
            q.remember(foot);
        }
        var here=m.player.blockPosition();
        q.camp=q.trail.peekFirst();
        if(q.camp.equals(here)){save(file,null);return null;}
        // Combat may have moved us a few blocks. Never drag a respawned player to a distant stale shaft.
        if(q.trail.stream().noneMatch(step->step.distSqr(here)<=16*16))return null;
        q.checkpoint=file;q.dimension=data.dimension;q.returning=true;
        q.message="恢复上次采矿的返程路线";
        return q;
    }
    private void stopDig(Minecraft m) {
        if(digTicks>0 && m.gameMode!=null)m.gameMode.stopDestroyBlock();
        digTicks=0;dig=null;original=null;
    }
    private void remember(BlockPos q) {
        if(!q.equals(trail.peekLast()))trail.addLast(q.immutable());
        supports.add(q.below());
    }
    private static boolean safeFloor(Minecraft m,BlockPos q) {
        if(Atlas.forbidden(q)||!m.level.isInWorldBounds(q) || !m.level.isLoaded(q) || !m.level.getWorldBorder().isWithinBounds(q))return false;
        var s=m.level.getBlockState(q);
        return s.isCollisionShapeFullBlock(m.level,q) && s.getFluidState().isEmpty()
            && !s.hasBlockEntity() && !s.is(Blocks.MAGMA_BLOCK) && !s.is(Blocks.POWDER_SNOW)
            && !s.is(Blocks.ICE) && !s.is(Blocks.PACKED_ICE) && !s.is(Blocks.BLUE_ICE)
            && !s.is(Blocks.SLIME_BLOCK) && !s.is(Blocks.HONEY_BLOCK);
    }
    private boolean allowed(Minecraft m,BlockPos q) {
        if(Atlas.forbidden(q)||!m.level.isInWorldBounds(q) || !m.level.isLoaded(q) || !m.level.getWorldBorder().isWithinBounds(q)
            || supports.contains(q) || q.equals(m.player.blockPosition().below()))return false;
        var s=m.level.getBlockState(q);
        if(Control.cfg.mineMode==1&&!limited&&destination==null&&!targets.contains(s.getBlock()))return false;
        if(s.hasBlockEntity() || (!NATURAL.contains(s.getBlock()) && !UNDERGROWTH.contains(s.getBlock()) && !targets.contains(s.getBlock())
            && !(destination!=null && STRONGHOLD.contains(s.getBlock()))))return false;
        if(m.level.getBlockState(q.above()).getBlock() instanceof FallingBlock)return false;
        for(Direction d:Direction.values()) {
            var r=q.relative(d);
            if(!m.level.isLoaded(r) || !m.level.getFluidState(r).isEmpty())return false;
            if(s.is(Blocks.OBSIDIAN) && m.level.getBlockState(r).is(Blocks.NETHER_PORTAL))return false;
        }
        return true;
    }
    private boolean exposed(Minecraft m,BlockPos q) {
        return allowed(m,q) && !m.player.getBoundingBox().intersects(new AABB(q)) && trace(m,q,false)!=null;
    }
    /** Prefer the least valuable plain pick that yields the actual drop. */
    private static String tool(Minecraft m,BlockState state) {
        String choice=null;int cost=Integer.MAX_VALUE;
        var inv=m.player.getInventory();
        boolean pick=state.requiresCorrectToolForDrops();
        for(int i=0;i<36;i++) {
            var stack=inv.getItem(i);String name=item(stack);
            if(stack.isEmpty() || ProtectedStacks.locked(stack) || Vitals.worn(stack) || stack.isEnchanted() || stack.getCustomName()!=null)continue;
            if(pick ? !name.endsWith("_pickaxe") || !stack.isCorrectToolForDrops(state) : !name.endsWith("_shovel"))continue;
            int value=switch(name.split("_",2)[0]) {
                case "wooden" -> 1;
                case "stone" -> 2;
                case "copper" -> 3;
                case "iron" -> 4;
                case "diamond" -> 5;
                case "netherite" -> 6;
                default -> 7;
            };
            if(value<cost){choice=name;cost=value;}
        }
        return choice;
    }
    private boolean readyTool(Minecraft m,BlockState state) {
        String name=tool(m,state);
        if(name==null) {
            if(state.requiresCorrectToolForDrops()) {
                if(destination!=null || camp.equals(m.player.blockPosition()))
                    throw new IllegalStateException("缺少可采下该方块的普通镐，请补充工具或耐久");
                markRestock("镐耐久不足");toolsExhausted=true;returning=true;stopDig(m);saveTrail();
                message="工具耐久不足，先回营地补充镐";return false;
            }
            if(!m.player.getMainHandItem().isDamageableItem())return true;
            var inv=m.player.getInventory();
            for(int i=0;i<9;i++)if(!inv.getItem(i).isDamageableItem()) {
                inv.setSelectedSlot(i);delay=2;return false;
            }
            // All hotbar slots are tools. Use a plain block instead of wearing down a pick on dirt.
            for(String filler:List.of("dirt","cobblestone","gravel","planks","stick")) {
                if(Workshop.count(m,filler)>0){equip=Workshop.equip(filler,8);return false;}
            }
            return true;
        }
        if(item(m.player.getMainHandItem()).equals(name))return true;
        equip=Workshop.equip(name,8);return false;
    }
    private void mine(Minecraft m) {
        var state=m.level.getBlockState(dig);
        if(state.isAir()) {
            if(targets.contains(original)){
                drop=dig;
                for(var side:Direction.values()){
                    var other=dig.relative(side);
                    if(targets.contains(m.level.getBlockState(other).getBlock())&&allowed(m,other)&&!linked.contains(other)&&linked.size()<24)linked.add(other);
                }
            }
            stopDig(m);delay=drop!=null?12:3;return;
        }
        if(!state.is(original) || !m.player.onGround() || !exposed(m,dig))
            throw new IllegalStateException("采矿位置变化或有落沙、液体，已停止");
        if(digTicks==0 && !readyTool(m,state))return;
        if(state.requiresCorrectToolForDrops() && !m.player.getMainHandItem().isCorrectToolForDrops(state))
            throw new IllegalStateException("当前工具无法获得矿物掉落");
        if(++digTicks>360)throw new IllegalStateException("方块长时间未破坏，请检查工具或保护区");
        var hit=trace(m,dig,false);
        face(m,hit);
        if(digTicks==1)m.gameMode.startDestroyBlock(dig,hit.getDirection());
        else m.gameMode.continueDestroyBlock(dig,hit.getDirection());
        if(digTicks%5==1)m.player.swing(InteractionHand.MAIN_HAND);
        message=(destination==null?"采集 "+id+" "+Workshop.count(m,id)+"/"+amount:"开凿安全阶梯")+" · Y="+dig.getY();
    }
    private void startDig(Minecraft m,BlockPos q) {
        dig=q.immutable();original=m.level.getBlockState(dig).getBlock();mine(m);
    }
    private boolean matchingDrop(ItemStack stack) {
        String path=item(stack);
        return id.equals(path) || (id.equals("flint") && path.equals("gravel"))
            || (id.equals("stone_material") && Set.of("cobblestone","cobbled_deepslate","blackstone").contains(path));
    }
    private boolean pickup(Minecraft m) {
        var q=drop;drop=null;
        var drops=m.level.getEntitiesOfClass(ItemEntity.class,new AABB(q).inflate(1.5,3,1.5),e->matchingDrop(e.getItem()));
        if(drops.isEmpty())return false;
        var nearest=drops.stream().filter(e->e.isAlive()&&m.player.distanceToSqr(e)<12.25)
            .min(Comparator.comparingDouble(e->m.player.distanceToSqr(e))).orElse(null);
        if(nearest==null)return false;
        collecting=new DropPickup(nearest,true);return true;
    }
    private void collect(Minecraft m){
        var here=m.player.blockPosition();
        if(m.player.onGround()&&!here.equals(trail.peekLast())){
            behind=trail.peekLast();remember(here);steps++;route.clear();search=null;
        }
        try{
            if(Workshop.count(m,id)<amount&&!collecting.tick(m)){message=collecting.status();return;}
        }catch(IllegalStateException ex){message="保持矿道安全，结束拾取";}
        collecting.cancel(m);collecting=null;delay=2;
    }
    private void walk(BlockPos b) {
        walking=b.immutable();nav=new Navigator(walking,0);
    }
    private void navigate(Minecraft m) {
        try {
            if(!nav.tick(m)){message=(returning?(Control.cfg.side?"沿矿道返回 · 留意左侧火把 · ":"沿矿道返回 · "):"步入矿道 · ")+nav.status();return;}
        }catch(IllegalStateException ex) {
            nav.cancel(m);nav=null;
            if(returning) {
                if(returnStride==1)throw ex;
                returnStride=1;return;
            }
            if(++retry>5)throw ex;
            forbidden.add(new Navigator.Edge(m.player.blockPosition(),walking));
            route.clear();search=null;return;
        }
        nav=null;delay=2;
        if(returning) {
            while(!trail.isEmpty() && !trail.peekLast().equals(walking))trail.removeLast();
            saveTrail();
            return;
        }
        behind=trail.peekLast();remember(walking);steps++;
        if(steps%6==1)saveTrail();
        if(walking.equals(route.peekFirst()))route.removeFirst();
        else route.clear();
        if(++refresh>=6){refresh=0;route.clear();search=null;}
    }
    private boolean goHome(Minecraft m) {
        if(!returning){returning=true;route.clear();search=null;saveTrail();message="材料已齐，沿矿道返回";}
        if(nav!=null){navigate(m);return false;}
        if(m.player.blockPosition().equals(camp) && m.player.onGround()){
            if(checkpoint!=null){
                if(!limited&&Workshop.count(m,id)>=amount)save(restockPath(),null);
                save(checkpoint,null);checkpoint=null;
            }
            if(Control.cfg.mineSupply&&!limited&&!localCoal&&destination==null&&refillCount<3&&Workshop.count(m,id)<amount&&
                    Set.of("镐耐久不足","火把用尽","饱食度偏低").contains(supplyReason)&&Atlas.load(m).places.containsKey("补给箱")){
                    lamps.cancel(m);atDepot=true;return false;
                }
                message=!supplyReason.isEmpty()?"已返营 · "+supplyReason+" · 备好工具、食物、空位与4支火把后续做":toolsExhausted?"已返回营地，需要补充镐":"已携带 "+Workshop.count(m,id)+" 个 "+id+" 返回";
            cancel(m);return true;
        }
        while(!trail.isEmpty() && trail.peekLast().equals(m.player.blockPosition()))trail.removeLast();
        if(trail.isEmpty())throw new IllegalStateException("返程路径已变化，请检查矿道");
        // Replan short sections, staying within the navigator's loaded search radius.
        var previous=trail.descendingIterator();
        BlockPos next=previous.next();
        for(int i=1;i<returnStride && previous.hasNext();i++)next=previous.next();
        walk(next);return false;
    }
    private boolean recycleGravel(Minecraft m) {
        if(placed!=null) {
            if(m.level.getBlockState(placed).is(Blocks.GRAVEL)) {
                var q=placed;placed=null;
                if(!exposed(m,q))throw new IllegalStateException("放置的砂砾无法安全采回");
                startDig(m,q);
            }else if(++wait>40)throw new IllegalStateException("砂砾未放置成功");
            return true;
        }
        if(!id.equals("flint") || Workshop.count(m,"gravel")==0)return false;
        if(!item(m.player.getMainHandItem()).equals("gravel")){equip=Workshop.equip("gravel",8);return true;}
        if(++placedCount>100*amount)throw new IllegalStateException("反复采掘砂砾未取得燧石");
        var hit=freeSpot(m,1);
        placed=hit.getBlockPos().above();wait=0;delay=5;message="反复筛取砂砾中的燧石";
        use(m,hit);return true;
    }

    /** A descending edge clears the lower column to four blocks and the upper to three. */
    static List<BlockPos> clearance(BlockPos a,BlockPos b) {
        int dy=b.getY()-a.getY();
        if(dy==0)return List.of(b.above(),b);
        if(dy<0)return List.of(a.above(2),b.above(2),b.above(),b.above(3),b);
        return List.of(a.above(2),a.above(3),b,b.above(),b.above(2));
    }
    private boolean advance(Minecraft m) {
        var a=m.player.blockPosition();var b=route.peekFirst();
        if(b==null)return false;
        var terrain=new Navigator.Terrain(m.level);
        boolean blocked=false;
        if(safeFloor(m,b.below()) && a.distSqr(b)<=2) {
            for(var q:clearance(a,b)) {
                if(terrain.open(q))continue;
                blocked=true;
                if(exposed(m,q)){startDig(m,q);return true;}
                var hit=m.level.clip(new ClipContext(m.player.getEyePosition(),Vec3.atCenterOf(q),
                    ClipContext.Block.OUTLINE,ClipContext.Fluid.NONE,m.player));
                var grass=hit.getBlockPos();
                if(hit.getType()==HitResult.Type.BLOCK && UNDERGROWTH.contains(m.level.getBlockState(grass).getBlock())
                    && exposed(m,grass)){startDig(m,grass);return true;}
            }
            if(!blocked && terrain.stand(b) && terrain.transition(a,b) && terrain.transition(b,a)){
                walk(b);return true;
            }
        }
        forbidden.add(new Navigator.Edge(a,b));route.clear();search=null;
        if(++failures>28)throw new IllegalStateException("无法清出双向通行的安全矿道");
        return false;
    }
    private final Deque<BlockPos> linked=new ArrayDeque<>();
    private boolean closeOre(Minecraft m) {
        while(!linked.isEmpty()){
            var v=linked.removeFirst();
            if(v.getY()<m.player.blockPosition().getY()||!targets.contains(m.level.getBlockState(v).getBlock())||!exposed(m,v))continue;
            startDig(m,v);return true;
        }
        var here=m.player.blockPosition();
        for(var q:BlockPos.withinManhattan(here,1,3,1)) {
            if(Math.abs(q.getX()-here.getX())+Math.abs(q.getZ()-here.getZ())!=1
                || q.getY()<here.getY() || !targets.contains(m.level.getBlockState(q).getBlock())
                || !exposed(m,q))continue;
            var foot=q.atY(here.getY());
            if(!safeFloor(m,foot.below()))continue;
            if(!m.level.getBlockState(foot).isAir() && !allowed(m,foot))continue;
            if(!m.level.getBlockState(foot.above()).isAir() && !allowed(m,foot.above()))continue;
            route.clear();search=null;route.add(foot);
            startDig(m,q);return true;
        }
        return false;
    }
    /**
     * A ruined frame or a cooled cave pool may be well outside the local scan.
     * Palette checks skip sections without our target, and getChunkNow never
     * generates new terrain. Reject active portal boundaries and wet blocks.
     */
    private BlockPos distantDeposit(Minecraft m,BlockPos here) {
        if(!id.equals("obsidian") && !id.equals("diamond"))return null;
        if(remoteVein!=null && !skipped.contains(remoteVein) && m.level.isLoaded(remoteVein)
            && targets.contains(m.level.getBlockState(remoteVein).getBlock()) && allowed(m,remoteVein))return remoteVein;
        int cx=here.getX()>>4,cz=here.getZ()>>4;
        int range=id.equals("obsidian")?6:3;
        double score=Double.MAX_VALUE;BlockPos best=null;
        for(int x=cx-range;x<=cx+range;x++)for(int z=cz-range;z<=cz+range;z++) {
            var chunk=m.level.getChunkSource().getChunkNow(x,z);
            if(chunk==null)continue;
            var sections=chunk.getSections();
            for(int i=sections.length-1;i>=0;i--) {
                var section=sections[i];
                if(section.hasOnlyAir() || !section.maybeHas(s->targets.contains(s.getBlock())))continue;
                int y0=m.level.getSectionYFromSectionIndex(i)<<4;
                for(int j=0;j<4096;j++) {
                    int dx=j&15,dz=(j>>4)&15,dy=j>>8;
                    if(!targets.contains(section.getBlockState(dx,dy,dz).getBlock()))continue;
                    var q=new BlockPos((x<<4)+dx,y0+dy,(z<<4)+dz);
                    double altitude=Math.abs(here.getY()-q.getY());
                    double cost=here.distSqr(q)+altitude*altitude;
                    if(cost>=score || skipped.contains(q) || !allowed(m,q)
                        || (!safeFloor(m,q.below()) && !safeFloor(m,q.below(2))))continue;
                    best=q;score=cost;
                }
            }
        }
        remoteVein=best;
        return best;
    }
    private BlockPos nearest(Minecraft m,BlockPos here) {
        // Only loaded client chunks are inspected. A candidate still needs a reachable mining face.
        int distance=id.equals("cobblestone") || id.equals("stone_material")?6:16;
        BlockPos best=null;double score=Double.POSITIVE_INFINITY;
        for(var q:BlockPos.betweenClosed(here.offset(-distance,-distance,-distance),here.offset(distance,6,distance))) {
            if((q.getX()==here.getX() && q.getZ()==here.getZ() && Math.abs(q.getY()-here.getY())<=4)
                || !m.level.isLoaded(q) || !targets.contains(m.level.getBlockState(q).getBlock())
                || skipped.contains(q) || !allowed(m,q))continue;
            double d=here.distSqr(q)+Math.abs(q.getY()-here.getY())*2;
            if(d>=score || (!safeFloor(m,q.below()) && !safeFloor(m,q.below(2))))continue;
            best=q.immutable();score=d;
        }
        return best==null?distantDeposit(m,here):best;
    }
    private void plan(Minecraft m) {
        var here=m.player.blockPosition();
        if(search==null) {
            if(destination!=null)search=new Search(m,here,destination,radius,false);
            else {
                vein=nearest(m,here);
                if(vein!=null)search=new Search(m,here,vein,0,true);
                else {
                    if(Control.cfg.mineMode==1&&!limited)throw new IllegalStateException("仅采自然暴露矿物，附近未见目标");
                    if(localCoal)throw new IllegalStateException("煤矿不可达，改用木炭");
                    if(limited)throw new IllegalStateException("附近没有可安全开采的石料，请靠近石坡后继续");
                    int level=switch(id) {
                        case "diamond","obsidian" -> Math.max(m.level.getMinY()+8,-56);
                        case "raw_iron","raw_gold" -> 16;
                        case "coal" -> 64;
                        default -> here.getY()-5;
                    };
                    int down=Math.clamp(here.getY()-level,0,8);
                    var dir=DIR[(steps/24+failures)%4];
                    if(Control.cfg.mineMode==2)dir=DIR[(steps/64+failures)%4];
                    int span=limited?8:Control.cfg.mineLength;
                    if(Control.cfg.mineMode==3){down=0;dir=DIR[(steps/span+failures)%4];}
                    var goal=here.relative(dir,span).below(Math.min(down,span));
                    search=new Search(m,here,goal,1.5,false);
                }
            }
        }
        message=destination==null?"规划采矿路线 · "+id:"规划前往目标的安全阶梯";
        long started=System.nanoTime();var path=search.step(m);Perf.record(m,"mine",started,search.visited);
        if(path==null)return;
        search=null;
        if(path.isEmpty()) {
            if(vein!=null)skipped.add(vein);
            if(++failures>28)throw new IllegalStateException("未找到不穿越岩浆、积水或悬崖的矿道");
            return;
        }
        route.addAll(path);
    }
    private record Node(BlockPos p,int cost,double score,Node parent) {}
    private final class Search {
        final BlockPos goal;
        final double range;
        final boolean ore;
        final Navigator.Terrain terrain;
        final PriorityQueue<Node> frontier=new PriorityQueue<>(Comparator.comparingDouble(Node::score));
        final Map<BlockPos,Integer> best=new HashMap<>();
        int visited;
        Search(Minecraft m,BlockPos from,BlockPos goal,double range,boolean ore) {
            this.goal=goal;this.range=range;this.ore=ore;
            terrain=new Navigator.Terrain(m.level);
            offer(from,0,null);
        }
        private void offer(BlockPos p,int cost,Node parent) {
            if(cost>=best.getOrDefault(p,Integer.MAX_VALUE))return;
            int dy=Math.abs(p.getY()-goal.getY()),xz=p.distManhattan(goal)-dy;
            best.put(p,cost);
            // A descending step can require five cuts. Bias the search enough to
            // explore deep feasible routes before exhausting the bounded budget.
            frontier.add(new Node(p,cost,cost+Math.max(xz,dy)*36+dy*12+xz*4,parent));
        }
        private boolean hit(BlockPos p) {
            return ore ? p.equals(goal) || p.above().equals(goal) : p.distSqr(goal)<=range*range;
        }
        private int cost(Minecraft m,Node from,BlockPos b) {
            if(!safeFloor(m,b.below()) || forbidden.contains(new Navigator.Edge(from.p,b)))return -1;
            // Do not use the side of a freshly cleared tunnel as a new floor.
            for(Node n=from;n!=null;n=n.parent) {
                if(n.p.getX()==b.getX() && n.p.getZ()==b.getZ() && Math.abs(n.p.getY()-b.getY())<=4)return -1;
            }
            int g=from.cost+10;
            for(var q:clearance(from.p,b)) {
                if(terrain.open(q))continue;
                if(!allowed(m,q))return -1;
                g+=targets.contains(m.level.getBlockState(q).getBlock())?1:4;
            }
            return g;
        }
        List<BlockPos> step(Minecraft m) {
            for(int i=0;i<75;i++) {
                if(frontier.isEmpty() || ++visited>2600)return List.of();
                Node node=frontier.remove();
                if(node.cost!=best.get(node.p))continue;
                if(hit(node.p)) {
                    List<BlockPos> path=new ArrayList<>();
                    for(Node n=node;n.parent!=null;n=n.parent)path.add(n.p);
                    Collections.reverse(path);return path;
                }
                for(var d:DIR)for(int dy:HEIGHT) {
                    var b=node.p.relative(d).above(dy);
                    if(best.getOrDefault(b,Integer.MAX_VALUE)<=node.cost+10)continue;
                    int g=cost(m,node,b);
                    if(g>=0)offer(b,g,node);
                }
            }
            return null;
        }
    }
    public boolean tick(Minecraft m) {
        var p=m.player;
        if(closed || p==null || m.level==null || m.gameMode==null || !Sense.solo(m))
            throw new IllegalStateException("采矿需要未开放局域网的单人世界");
        if(p.isCreative() || p.isSpectator() || p.isInWater() || p.isInLava() || !p.isAlive())
            throw new IllegalStateException("采矿需要安全的生存模式环境");
        if(resumed!=null)return resumed.tick(m);
        if(atDepot)return supply(m);
        if(m.gui.screen()!=null)throw new IllegalStateException("已打开其他界面，停止采矿");
        if(++ticks>120000 || steps>520)throw new IllegalStateException("采矿超出本次探索范围，请更换矿区");
        if(delay>0){delay--;return false;}
        if(camp==null) {
            if(!p.onGround())return false;
            camp=p.blockPosition().immutable();remember(camp);
            if(destination==null) {
                checkpoint=limited?supplyPath(m):path(m);dimension=m.level.dimension().identifier().toString();
                var sample=targets.iterator().next().defaultBlockState();
                if(Workshop.count(m,id)<amount && sample.requiresCorrectToolForDrops() && tool(m,sample)==null)
                    throw new IllegalStateException("缺少可采下 "+id+" 的普通镐，请先补充工具");
                reloadRoute(m);if(refillCount>0&&outbound.isEmpty())throw new IllegalStateException("补给后无法复核原矿道，未另开新矿井");if(outbound.isEmpty()&&id.equals("obsidian") && Workshop.count(m,id)<amount)caster=PoolCaster.optional(m);
            }
        }
        if(caster!=null) {
            if(p.onGround() && !p.blockPosition().equals(trail.peekLast())) {
                remember(p.blockPosition());
                if(trail.size()%8==2)saveTrail();
            }
            try {
                if(!caster.tick(m)){message=caster.status();return false;}
                message=caster.status();
            }catch(IllegalStateException unavailable) {
                message="水桶路线受阻，改寻安全黑曜石 · "+unavailable.getMessage();
            }
            caster.cancel(m);caster=null;delay=12;return false;
        }
        if(equip!=null){if(equip.tick(m))equip=null;return false;}
        if(dig!=null){mine(m);return false;}
        if(nav!=null){navigate(m);return false;}
        if(collecting!=null){collect(m);return false;}
        if(!p.onGround())return false;
        if((Pilot.run!=null||Pilot.job!=null) && !limited && m.level.dimension()==net.minecraft.world.level.Level.OVERWORLD){
            if(Workshop.usable(m,"torch")>0)carriedLight=true;
            lamps.returning(returning);
            if(lamps.tick(m,behind)){message=lamps.status();return false;}
            if(!returning && destination==null && carriedLight && Workshop.usable(m,"torch")==0 && MineLight.dark(m)){
                markRestock("火把用尽");message="火把用尽，返回营地补给";return goHome(m);
            }
        }
        if(destination!=null && p.blockPosition().distSqr(destination)<=radius*radius){cancel(m);return true;}
        if(destination==null && (returning || Workshop.count(m,id)>=amount))return goHome(m);
        if(destination==null&&!limited&&camp.distSqr(p.blockPosition())>=Control.cfg.mineRadius*Control.cfg.mineRadius){
            supplyReason="已达矿井范围";return goHome(m);
        }
        if(destination==null&&!limited&&trail.size()>1&&(p.getInventory().getFreeSlot()<0||p.getFoodData().getFoodLevel()<=8)){
            markRestock(p.getInventory().getFreeSlot()<0?"背包已满":"饱食度偏低");return goHome(m);
        }
        if(p.getInventory().getFreeSlot()<0)throw new IllegalStateException("背包已满，请留出背包空间后继续采矿");
        if(!returning&&!outbound.isEmpty()&&followRestock(m))return false;
        if(localCoal && steps>=8)return goHome(m);
        if(limited && steps>=24)throw new IllegalStateException("已达补料采矿范围，请检查矿道后继续");
        if(drop!=null && pickup(m))return false;
        if(recycleGravel(m))return false;
        if(destination==null && closeOre(m))return false;
        if(!route.isEmpty()){advance(m);return false;}
        plan(m);return false;
    }
}
