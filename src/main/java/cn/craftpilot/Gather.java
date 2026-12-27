package cn.craftpilot;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.phys.AABB;
import java.util.*;

/** Follow a trunk to its drops and require an inventory delta before counting success. */
final class Gather implements RunStep {
    private final int want;
    private boolean whole;
    final List<Object> harvest=new ArrayList<>();
    Gather whole(){whole=true;return this;}
    private final LinkedHashMap<BlockPos,String> tree=new LinkedHashMap<>();
    private void lockTree(Minecraft m){
        String id=Pilot.block(m,trunk);
        BlockPos base=trunk;
        while(confirmed.contains(base.below())&&id.equals(Pilot.block(m,base.below())))base=base.below();
        for(int i=0;i<32&&confirmed.contains(base)&&id.equals(Pilot.block(m,base));i++,base=base.above())
            tree.put(base.immutable(),id);
    }
    static int bestAxe(Minecraft m){
        var inv=m.player.getInventory();float best=1;int slot=-1;
        for(int i=0;i<36;i++){
            var s=inv.getItem(i);
            if(s.isEmpty()||!SurvivalHands.item(s).endsWith("_axe")||ProtectedStacks.locked(s)
                ||s.getCustomName()!=null||s.isDamageableItem()&&s.getMaxDamage()-s.getDamageValue()<=1)continue;
            float speed=s.getDestroySpeed(net.minecraft.world.level.block.Blocks.OAK_LOG.defaultBlockState());
            if(speed>best){best=speed;slot=i;}
        }
        return slot;
    }
    private boolean readyHands(Minecraft m){
        var inv=m.player.getInventory();int slot=bestAxe(m);
        if(slot>=9){
            if(m.player.containerMenu!=m.player.inventoryMenu||!m.player.inventoryMenu.getCarried().isEmpty())
                throw new IllegalStateException("请先关闭容器并放下光标物品");
            for(int i=0;i<9;i++)if(!Control.cfg.protectedSlots.contains(i)&&!ProtectedStacks.locked(inv.getItem(i))){
                m.gameMode.handleContainerInput(m.player.inventoryMenu.containerId,slot,i,net.minecraft.world.inventory.ContainerInput.SWAP,m.player);
                cooldown=2;return false;
            }
            throw new IllegalStateException("没有可切换斧头的快捷栏");
        }
        if(slot<0){
            for(int i=0;i<9;i++)if(inv.getItem(i).isEmpty()&&!Control.cfg.protectedSlots.contains(i)){slot=i;break;}
            if(slot<0)for(int i=0;i<9;i++)if(!inv.getItem(i).isDamageableItem()&&!ProtectedStacks.locked(inv.getItem(i))){slot=i;break;}
            if(slot<0)throw new IllegalStateException("请留一个空手格，避免用镐砍树");
        }
        if(inv.getSelectedSlot()!=slot){inv.setSelectedSlot(slot);return false;}
        return true;
    }
    // Isolated canopy experiment: open a direct line to a verified natural trunk.
    private BlockPos leaf,leafTarget;
    private int leafTicks,openedLeaves;
    private boolean canopyTrial(Minecraft m){
        return RunRecorder.progression(m)&&Boolean.getBoolean("pilot.canopyTrial")&&scout;
    }
    private boolean supportedToHarvest(Minecraft m,BlockPos q){
        var p=m.player;var box=p.getBoundingBox();
        if(!m.level.isLoaded(q)||Atlas.forbidden(q)||q.equals(p.blockPosition().below())
            ||q.getY()>=p.blockPosition().getY()||!p.onGround()||p.isInWater()||p.isOnFire()
            ||Combat.threat(m)||Vitals.emergency(m)||p.getHealth()<16||p.getFoodData().getFoodLevel()<14)return false;
        if(box.maxX>q.getX()&&box.minX<q.getX()+1&&box.maxZ>q.getZ()&&box.minZ<q.getZ()+1)return false;
        if(!new Navigator.Terrain(m.level).stand(p.blockPosition()))return false;
        var state=m.level.getBlockState(q);var persistent=net.minecraft.world.level.block.state.properties.BlockStateProperties.PERSISTENT;
        if(!state.is(net.minecraft.tags.BlockTags.LEAVES)||!state.hasProperty(persistent)||state.getValue(persistent)
            ||state.hasBlockEntity()||!state.getFluidState().isEmpty()||Sense.mineHit(m,q)==null)return false;
        if(!q.below().equals(leafTarget)||!m.level.isLoaded(leafTarget)||!confirmed.contains(leafTarget)
            ||!Pilot.block(m,leafTarget).endsWith("_log")||Atlas.forbidden(leafTarget))return false;
        // The one leaf being cleared must be immediately over solid trunk, away from the player's support.
        return m.level.getBlockState(leafTarget).isCollisionShapeFullBlock(m.level,leafTarget)
            &&m.level.getBlockState(q.above()).isAir();
    }
    private boolean findCanopyOpening(Minecraft m){
        if(!canopyTrial(m)||openedLeaves>=2||!tree.isEmpty()||leaf!=null||!m.player.onGround())return false;
        var here=m.player.blockPosition();
        if(!m.level.getBlockState(here.below()).is(net.minecraft.tags.BlockTags.LEAVES))return false;
        for(var q:logs){
            if(q.getY()!=here.getY()-2||q.distSqr(here)>10||blocked.contains(q))continue;
            leafTarget=q;
            if(!supportedToHarvest(m,q.above()))continue;
            leaf=q.above().immutable();leafTicks=0;
            if(Pilot.run!=null)Pilot.run.j.recorder.write(m,Pilot.run.j,"canopy_start",Map.of("leaf",leaf.toShortString(),"trunk",q.toShortString(),"standing",here.toShortString()));
            return true;
        }
        leafTarget=null;return false;
    }
    private boolean clearCanopy(Minecraft m){
        var p=m.player;
        if(m.level.getBlockState(leaf).isAir()){
            m.gameMode.stopDestroyBlock();openedLeaves++;
            if(Pilot.run!=null)Pilot.run.j.recorder.write(m,Pilot.run.j,"canopy_open",Map.of("leaf",leaf.toShortString(),"trunk",leafTarget.toShortString(),"inReach",Sense.mineHit(m,leafTarget)!=null));
            leaf=null;leafTarget=null;leafTicks=0;cooldown=3;scanning=false;return false;
        }
        if(!supportedToHarvest(m,leaf)||++leafTicks>30)throw new IllegalStateException("树冠遮挡或安全条件变化");
        if(!readyHands(m)){leafTicks--;return false;}
        var hit=Sense.mineHit(m,leaf);
        if(hit==null)throw new IllegalStateException("树冠射线变化");
        var d=hit.getLocation().subtract(p.getEyePosition());
        p.setYRot((float)Math.toDegrees(Math.atan2(-d.x,d.z)));
        p.setXRot((float)-Math.toDegrees(Math.atan2(d.y,Math.hypot(d.x,d.z))));
        if(leafTicks==1)m.gameMode.startDestroyBlock(leaf,hit.getDirection());
        else m.gameMode.continueDestroyBlock(leaf,hit.getDirection());
        if(leafTicks%4==1)p.swing(InteractionHand.MAIN_HAND);
        message="清理目标树干上方的一片天然树叶";return false;
    }
    private int ticks, cooldown, digTicks, removed;
    private Navigator nav;
    private BlockPos trunk;
    private DropPickup pickup;
    private BlockPos cut;
    private int waitDrop;
    private final Set<Integer> missed=new HashSet<>();
    private int before;
    private String sapling;
    private final Map<BlockPos,String> roots=new LinkedHashMap<>();
    private BlockPos replant;
    private int replantWait,seedWait,plantMoves;
    private DropPickup seedPickup;
    private Navigator plantWalk;
    private final Set<BlockPos> confirmed=new HashSet<>();
    private boolean plant(Minecraft m){
        if(Pilot.job==null||!Pilot.job.goal.contains("补种")||roots.isEmpty())return true;
        if(replant!=null){
            if(Pilot.block(m,replant).equals("minecraft:"+roots.get(replant))){
                Pilot.job.event("sapling",replant.toShortString());roots.remove(replant);replant=null;seedWait=plantMoves=0;return roots.isEmpty();
            }
            if(++replantWait>30)throw new IllegalStateException("未核实补种 "+replant.toShortString());
            return false;
        }
        var q=roots.keySet().iterator().next();var id=roots.get(q);
        if(plantWalk!=null){
            if(plantWalk.tick(m)){plantWalk.cancel(m);plantWalk=null;}
            message="返回树根准备补种";return false;
        }
        if(seedPickup!=null){
            if(Workshop.usable(m,id)>0||seedPickup.tick(m)){seedPickup.cancel(m);seedPickup=null;}
            message="拾取对应树苗";return false;
        }
        if(Workshop.usable(m,id)<1){
            if(++seedWait>120)throw new IllegalStateException("原木已入包，补种缺少 "+id);
            if(seedWait%10==1)seedPickup=DropPickup.choose(m,m.level.getEntitiesOfClass(ItemEntity.class,new AABB(q).inflate(8),e->
                e.isAlive()&&SurvivalHands.item(e.getItem()).equals(id)&&DropPickup.fits(m,e)&&!Atlas.forbidden(e.blockPosition())));
            message="等待附近树苗掉落";return false;
        }
        if(!m.level.getBlockState(q).isAir()||Atlas.forbidden(q))throw new IllegalStateException("树根处已被占用");
        if(!Combat.equip(m,id))return false;
        var hit=SurvivalHands.trace(m,q.below(),true);
        if(hit==null||m.player.getBoundingBox().intersects(new AABB(q))){
            if(++plantMoves>3)throw new IllegalStateException("树根被遮挡，补种位置 "+q.toShortString());
            var grid=new Navigator.Terrain(m.level);
            for(var dir:net.minecraft.core.Direction.Plane.HORIZONTAL){
                var v=q.relative(dir);if(!grid.stand(v)||v.equals(m.player.blockPosition()))continue;
                plantWalk=new Navigator(v,0);return false;
            }
            throw new IllegalStateException("树根附近没有安全补种位置");
        }
        replant=q;replantWait=0;SurvivalHands.use(m,hit);message="核实新树苗";return false;
    }
    private BlockPos approach;
    private String message="寻找原木";
    private final Set<BlockPos> blocked=new HashSet<>();
    private final boolean scout;
    private final Set<BlockPos> searched=new HashSet<>();
    private BlockPos origin;
    private boolean traveling;
    Gather(int want){this(want,false);}
    Gather(int want,boolean scout){this.want=want;this.scout=scout;}
    private int range(){return Pilot.job==null?48:Pilot.job.rules.range;}
    private boolean searchFurther(Minecraft m){
        if(!scout||searched.size()>=4)return false;
        var here=m.player.blockPosition();
        int minRange=Navigator.enhanced()?7:16;
        var next=GateRoute.nearest(m,b->b.is(net.minecraft.tags.BlockTags.LOGS),3,blocked,q->
            q.distSqr(origin)<=range()*range() && q.distSqr(here)>minRange*minRange && Math.abs(q.getY()-here.getY())<=10
            && searched.stream().noneMatch(old->old.distSqr(q)<36)
            && Pilot.block(m,q).endsWith("_log") && natural(m,q));
        if(next==null)return false;
        searched.add(next);
        var grid=new Navigator.Terrain(m.level);
        BlockPos view=null;
        for(var q:BlockPos.withinManhattan(next,4,5,4)){
            if(q.distSqr(origin)>48*48 || q.getY()>next.getY()+1 || !grid.stand(q))continue;
            if(view==null || here.distSqr(q)<here.distSqr(view))view=q.immutable();
        }
        if(view!=null){
            nav=new Navigator(view,1.5);traveling=true;
            message="发现远处树冠，正在接近";
        }
        cooldown=3;
        return true;
    }
    public String status(){return message;}
    public boolean mining(){return digTicks>0;}
    public void cancel(Minecraft m){
        if(plantWalk!=null)plantWalk.cancel(m);
        if(seedPickup!=null)seedPickup.cancel(m);
        if(nav!=null)nav.cancel(m);
        if(pickup!=null)pickup.cancel(m);
        if((digTicks>0||leafTicks>0) && m.gameMode!=null)m.gameMode.stopDestroyBlock();
        digTicks=0;
    }
    private final List<BlockPos> logs=new ArrayList<>();
    private final ArrayDeque<BlockPos> todo=new ArrayDeque<>();
    private final Set<BlockPos> visited=new HashSet<>();
    private Iterator<BlockPos> scan;
    private BlockPos scanStart;
    private boolean scanning;
    private BlockPos nextTree(Minecraft m){
        var p=m.player;
        BlockPos here=p.blockPosition();
        var grid=new Navigator.Terrain(m.level);
        if(!scanning||!here.equals(scanStart)){
            logs.clear();todo.clear();visited.clear();scanning=true;scanStart=here;
            scan=BlockPos.withinManhattan(here,16,9,16).iterator();
            todo.add(here);visited.add(here);
        }
        int budget=1024;
        while(scan.hasNext()){
            if(--budget<0)return null;
            var q=scan.next();if(!tree.isEmpty()&&!tree.containsKey(q))continue;
            if(Atlas.forbidden(q)||q.distSqr(origin)>range()*range()||!m.level.isLoaded(q)||blocked.contains(q)||!Pilot.block(m,q).endsWith("_log")||q.equals(here.below())||!natural(m,q))continue;
            if(Sense.mineHit(m,q)!=null){scanning=false;approach=here;return q.immutable();}
            logs.add(q.immutable());
        }
        if(logs.isEmpty()){scanning=false;return null;}
        // Choose a reachable viewpoint first. A log can be high above the ground or behind leaves.
        int perTick=Math.max(12,Math.min(80,3200/Math.max(1,logs.size())));
        var eyeHeight=p.getEyeY()-p.getY();
        while(!todo.isEmpty()&&visited.size()<2500){
            if(--perTick<0)return null;
            var feet=todo.remove();
            for(var q:logs){
                if(Math.abs(feet.getX()-q.getX())>2||Math.abs(feet.getZ()-q.getZ())>2
                    ||q.getY()<feet.getY()-1||q.getY()>feet.getY()+4||feet.equals(q.above()))continue;
                var eye=net.minecraft.world.phys.Vec3.atBottomCenterOf(feet).add(0,eyeHeight,0);
                var end=net.minecraft.world.phys.Vec3.atCenterOf(q);
                if(eye.distanceTo(end)>p.blockInteractionRange()-.2)continue;
                var hit=m.level.clip(new net.minecraft.world.level.ClipContext(eye,end,
                    net.minecraft.world.level.ClipContext.Block.OUTLINE,net.minecraft.world.level.ClipContext.Fluid.NONE,p));
                if(hit.getType()==net.minecraft.world.phys.HitResult.Type.BLOCK&&hit.getBlockPos().equals(q)){
                    scanning=false;approach=feet;return q;
                }
            }
            for(var d:net.minecraft.core.Direction.Plane.HORIZONTAL){
                var n=feet.relative(d);
                if(!grid.stand(n))n=grid.stand(n.above())?n.above():n.below();
                if(visited.contains(n)||!grid.stand(n)||!grid.transition(feet,n))continue;
                visited.add(n);todo.add(n);
            }
        }
        scanning=false;return null;
    }
    private boolean natural(Minecraft m,BlockPos q){
        if(Atlas.forbidden(q)||origin!=null&&q.distSqr(origin)>range()*range())return false;
        if(confirmed.contains(q))return true;
        String log=Pilot.block(m,q);
        if(!log.startsWith("minecraft:")||Atlas.forbidden(q))return false;
        var axis=net.minecraft.world.level.block.state.properties.BlockStateProperties.AXIS;
        var base=q.immutable();
        for(int i=0;i<16&&Pilot.block(m,base.below()).equals(log);i++)base=base.below();
        var soil=m.level.getBlockState(base.below());
        if(!soil.is(net.minecraft.tags.BlockTags.DIRT)&&!soil.is(net.minecraft.world.level.block.Blocks.MANGROVE_ROOTS))return false;
        var column=new ArrayList<BlockPos>();var top=base;
        for(int i=0;i<32&&Pilot.block(m,top).equals(log);i++,top=top.above()){
            var state=m.level.getBlockState(top);
            if(origin!=null&&top.distSqr(origin)>range()*range()||Atlas.forbidden(top)||state.hasProperty(axis)&&state.getValue(axis)!=net.minecraft.core.Direction.Axis.Y)return false;
            for(var dir:net.minecraft.core.Direction.Plane.HORIZONTAL){
                var neighbor=top.relative(dir);var b=m.level.getBlockState(neighbor);String type=Pilot.block(m,neighbor);
                if(b.hasBlockEntity()||type.endsWith("_planks")||type.endsWith("_door")||type.endsWith("_stairs")||type.endsWith("_fence")||type.endsWith("_slab")||type.contains("lantern"))return false;
            }
            column.add(top.immutable());
        }
        if(column.size()<2||!column.contains(q))return false;
        int leaves=0;var persistent=net.minecraft.world.level.block.state.properties.BlockStateProperties.PERSISTENT;
        for(var a:BlockPos.betweenClosed(top.offset(-1,-1,-1),top.offset(1,1,1))){
            var state=m.level.getBlockState(a);
            if(state.is(net.minecraft.tags.BlockTags.LEAVES)&&state.hasProperty(persistent)&&!state.getValue(persistent))leaves++;
        }
        if(leaves<3)return false;
        confirmed.addAll(column);return true;
    }
    public boolean tick(Minecraft m){
        var p=m.player;
        if(origin==null)origin=p.blockPosition().immutable();
        int count=Workshop.count(m,"log");
        tree.entrySet().removeIf(e->blocked.contains(e.getKey())||!m.level.isLoaded(e.getKey())||!e.getValue().equals(Pilot.block(m,e.getKey())));
        if(count>=want&&(!whole||tree.isEmpty()&&trunk==null&&cut==null&&pickup==null)){
            if(pickup!=null){pickup.cancel(m);pickup=null;}
            if(nav!=null){nav.cancel(m);nav=null;}
            if(digTicks>0){m.gameMode.stopDestroyBlock();digTicks=0;}
            return plant(m);
        }
        if(p.isCreative())throw new IllegalStateException("采木需要生存模式的方块掉落");
        if(p.getInventory().getFreeSlot()<0){
            boolean room=false;
            for(int i=0;i<36;i++){
                var stack=p.getInventory().getItem(i);
                if(SurvivalHands.item(stack).endsWith("_log")&&stack.getCount()<stack.getMaxStackSize()){room=true;break;}
            }
            if(!room)throw new IllegalStateException("请留出背包空间");
        }
        if(++ticks>6000 || removed>want+(whole?34:2))throw new IllegalStateException("没有拾取到足够原木，暂停采集");
        if(cooldown>0){cooldown--;return false;}
        if(leaf!=null)return clearCanopy(m);
        if(pickup!=null){
            if(count>before&&!pickup.groupPending()){pickup.cancel(m);pickup=null;cut=null;cooldown=2;return false;}
            try{
                if(!pickup.tick(m)){message="拾取原木 · "+pickup.status();return false;}
            }catch(IllegalStateException ex){
                missed.add(pickup.item.getId());pickup.cancel(m);message=ex.getMessage();
            }
            pickup=null;cooldown=2;return false;
        }
        if(cut!=null&&count>before)cut=null;
        if(trunk==null&&nav==null){
            var range=cut==null?p.getBoundingBox().inflate(5,3,5):new AABB(cut).inflate(4,8,4);
            var nearest=DropPickup.choose(m,m.level.getEntitiesOfClass(ItemEntity.class,range,e->e.isAlive()&&!missed.contains(e.getId())
                &&SurvivalHands.item(e.getItem()).endsWith("_log")&&p.distanceToSqr(e)<121));
            if(nearest!=null){
                pickup=nearest;before=count;message="追踪原木落点";return false;
            }
            if(cut!=null&&++waitDrop<=16){message="等待原木掉落";return false;}
            cut=null;
        }
        if(nav==null&&!p.onGround())return false;
        if(nav!=null){
            try{
                if(!nav.tick(m)){message=(traveling?"前往林地 · ":"接近树干 · ")+nav.status();return false;}
                if(!traveling && Sense.mineHit(m,trunk)==null){blocked.add(trunk);trunk=null;}
            }catch(IllegalStateException ex){
                nav.cancel(m);
                if(blocked.size()>=8)throw ex;
                if(trunk!=null)blocked.add(trunk);trunk=null;
            }
            nav=null;cooldown=6;traveling=false;return false;
        }
        if(trunk==null){
            if(!scanning)for(var q:tree.keySet()){
                if(!Atlas.forbidden(q)&&Sense.mineHit(m,q)!=null){trunk=q;break;}
            }
            long start=System.nanoTime();if(trunk==null)trunk=nextTree(m);Perf.record(m,"forest",start,visited.size());
            if(scanning){message="分段检查树冠与落脚点";return false;}
            if(trunk==null){
                if(!tree.isEmpty()){
                    blocked.addAll(tree.keySet());tree.clear();message="树顶不可安全触及，保留高处原木";return false;
                }
                if(findCanopyOpening(m))return false;
                if(searchFurther(m))return false;
                throw new IllegalStateException((scout?"附近已加载区域":"16 格范围内")+"没有可达的带树冠原木");
            }
            if(tree.isEmpty())lockTree(m);
            if(Sense.mineHit(m,trunk)==null){nav=new Navigator(approach,0);return false;}
        }
        if(digTicks==0){
            if(!tree.containsKey(trunk)){trunk=null;return false;}
            if(!readyHands(m))return false;
            before=count;
            String name=Pilot.block(m,trunk);
            sapling=name.matches("minecraft:(oak|birch|spruce|cherry|acacia|jungle|dark_oak|pale_oak)_log")?name.substring(10,name.length()-4)+"_sapling":null;
        }
        if(m.level.getBlockState(trunk).isAir()){
            m.gameMode.stopDestroyBlock();digTicks=0;removed++;
            harvest.add(Map.of("pos",trunk.toShortString(),"tool",SurvivalHands.item(p.getMainHandItem()),"remaining",tree.size()));
            if(sapling!=null&&m.level.getBlockState(trunk.below()).is(net.minecraft.tags.BlockTags.DIRT))roots.put(trunk,sapling);
            cut=trunk;trunk=null;waitDrop=0;message="等待原木掉落";
            return false;
        }
        var hit=Sense.mineHit(m,trunk);
        if(!tree.containsKey(trunk)||Atlas.forbidden(trunk)||origin==null||trunk.distSqr(origin)>range()*range()||hit==null || !Pilot.block(m,trunk).endsWith("_log") || !p.onGround() || ++digTicks>160)
            throw new IllegalStateException("树干被遮挡或挖掘超时");
        var d=hit.getLocation().subtract(p.getEyePosition());
        p.setYRot((float)Math.toDegrees(Math.atan2(-d.x,d.z)));
        p.setXRot((float)-Math.toDegrees(Math.atan2(d.y,Math.hypot(d.x,d.z))));
        if(digTicks==1)m.gameMode.startDestroyBlock(trunk,hit.getDirection());
        else m.gameMode.continueDestroyBlock(trunk,hit.getDirection());
        if(digTicks%5==1)p.swing(InteractionHand.MAIN_HAND);
        message=(bestAxe(m)>=0?"斧砍":"徒手采木")+" · 本树余 "+tree.size()+" · "+count+" / "+want;
        return false;
    }
}

