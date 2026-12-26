package cn.craftpilot;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.phys.*;
import static cn.craftpilot.SurvivalHands.*;

final class TargetWork implements RunStep {
    static final Map<String,String> names=Map.ofEntries(
        Map.entry("上藤蔓","vine_up"),Map.entry("下藤蔓","vine_down"),Map.entry("上水电梯","bubble_up"),Map.entry("下水电梯","bubble_down"),
        Map.entry("灌溉水渠","irrigate"),Map.entry("灌溉农田","irrigate"),Map.entry("架桥","bridge"),Map.entry("拆除自建桥","unbridge"),
        Map.entry("拴回坐骑","tie"),Map.entry("回收自放船","recover_boat"),Map.entry("寻找水下宝箱","dive"),Map.entry("水下寻宝","dive"),
        Map.entry("穿过木门","pass"),Map.entry("穿过栅栏门","pass"),Map.entry("穿过门","pass"),Map.entry("打开木门","open"),Map.entry("关闭木门","close"),Map.entry("打开栅栏门","open"),Map.entry("关闭栅栏门","close"),
        Map.entry("禁区第一角","area_begin"),Map.entry("禁区第二角","area_end"),Map.entry("撤销上个禁区","area_undo"),Map.entry("规划农田","farm_plan"),Map.entry("登记补给箱","supplybox"),Map.entry("回收这个潜影盒","box_recover"),Map.entry("登记矿物箱","orebox"),Map.entry("登记食物箱","foodbox"),Map.entry("登记杂物箱","miscbox"),
        Map.entry("登记出货箱","frombox"),Map.entry("登记收货箱","tobox"),Map.entry("授权熔炉","furnace"),Map.entry("开门","open"),Map.entry("关门","close"),Map.entry("检查红石","circuit"),Map.entry("采蜂蜜","honey"),
        Map.entry("耕地","till"),Map.entry("上梯子","climb"),Map.entry("下梯子","descend"),Map.entry("补种树苗","sapling"),
        Map.entry("寻找村庄","village"),Map.entry("查看库存","stock"),Map.entry("标记矿口","shaft"));
    final String action;
    BlockPos target;
    int wait,age,before;
    boolean issued,opened;
    String message="检查指向目标",original,plant;
    private final RunStep helper;
    TargetWork(String act){
        action=act;
        helper=switch(act){
            case "vine_up","vine_down","bubble_up","bubble_down"->new VerticalTransit(act);
            case "farm_plan"->new FarmPlan();
            case "box_recover"->new BoxRecovery();
            case "irrigate"->new Irrigation();
            case "village"->new Survey("village");
            case "bridge","unbridge"->new Footbridge(act.equals("unbridge"));
            case "dive"->new DiveSurvey();
            case "tie","recover_boat"->new Mooring(act.equals("tie"));
            default->null;
        };
    }
    public boolean mining(){return helper!=null&&helper.mining();}
    public String status(){return helper!=null?helper.status():message;}
    public void cancel(Minecraft m){
        if(helper!=null)helper.cancel(m);
        if(action.equals("climb")||action.equals("descend")){m.options.keyUp.setDown(false);m.options.keyJump.setDown(false);m.options.keyShift.setDown(false);}
        if(ownsScreen(m))m.player.closeContainer();
    }
    public boolean ownsScreen(Minecraft m){return helper!=null?helper.ownsScreen(m):opened&&m.player!=null&&(m.player.containerMenu instanceof net.minecraft.world.inventory.ChestMenu||m.player.containerMenu instanceof net.minecraft.world.inventory.ShulkerBoxMenu);}
    boolean ladder(Minecraft m){
        var p=m.player;var q=p.blockPosition();var state=m.level.getBlockState(q);boolean up=action.equals("climb");
        if(age==1){
            if(!state.is(Blocks.LADDER))throw new IllegalStateException("请站在梯子内再启动");
            target=q;for(int i=0;i<24;i++){
                var next=up?target.above():target.below();
                if(!m.level.isLoaded(next)||Atlas.forbidden(next))throw new IllegalStateException("梯子超出已加载范围");
                if(!m.level.getBlockState(next).is(Blocks.LADDER))break;
                target=next;
            }
            if(up)target=target.above().relative(state.getValue(LadderBlock.FACING).getOpposite());
            if(!new Navigator.Terrain(m.level).stand(target)&&!( !up&&m.level.getBlockState(target.below()).isCollisionShapeFullBlock(m.level,target.below())))
                throw new IllegalStateException("梯子出口没有安全落脚点");
            if(!up)for(int i=1;i<=3;i++)if(!m.level.getFluidState(target.above(i)).isEmpty())throw new IllegalStateException("梯子进水");
            p.setYRot(state.getValue(LadderBlock.FACING).getOpposite().toYRot());
        }
        if(p.onGround()&&q.equals(target)){cancel(m);message="已到梯子出口";return true;}
        if(age>220||p.fallDistance>1.2||p.isInWater()||p.isInLava()||!state.is(Blocks.LADDER)&&Math.abs(p.getY()-target.getY())>1.5)
            throw new IllegalStateException("梯子路线已改变");
        if(!up&&q.equals(target)&&p.getY()<q.getY()+.15){cancel(m);return true;}
        m.options.keyUp.setDown(up);m.options.keyJump.setDown(up&&p.getY()>target.getY()-1.4);message="沿梯子移动";return false;
    }
    public boolean tick(Minecraft m){
        var p=m.player;age++;
        if(helper!=null){
            if(Combat.threat(m)&&!action.equals("dive"))throw new IllegalStateException("附近有威胁，已中止操作");
            return helper.tick(m);
        }
        if(age>2400||Combat.threat(m))throw new IllegalStateException("附近有威胁或目标超时");
        if(action.equals("climb")||action.equals("descend"))return ladder(m);
        if(action.startsWith("area_")){
            if(action.equals("area_undo")){message=Atlas.area(m,action,p.blockPosition());return true;}
            if(!(m.hitResult instanceof BlockHitResult h)||h.getType()!=HitResult.Type.BLOCK)throw new IllegalStateException("请对准矩形禁区的角落");
            message=Atlas.area(m,action,h.getBlockPos());return true;
        }
        if(action.equals("shaft")){Atlas.mark(m,"矿口",p.blockPosition(),false);message="已记录矿口";return true;}
        if(target==null){
            if(!(m.hitResult instanceof BlockHitResult h)||h.getType()!=HitResult.Type.BLOCK)throw new IllegalStateException("请先对准要操作的方块");
            target=h.getBlockPos().immutable();original=Pilot.block(m,target);
            if(Atlas.forbidden(target))throw new IllegalStateException("目标处于禁区");
        }
        if(wait-->0)return false;
        var s=m.level.getBlockState(target);
        if(issued){
            boolean ok=switch(action){
                case "open","close"->s.hasProperty(BlockStateProperties.OPEN)&&s.getValue(BlockStateProperties.OPEN)==action.equals("open")&&original.equals(Pilot.block(m,target));
                case "till"->s.is(Blocks.FARMLAND);
                case "honey"->s.hasProperty(BeehiveBlock.HONEY_LEVEL)&&s.getValue(BeehiveBlock.HONEY_LEVEL)==0&&Workshop.count(m,"honey_bottle")>before;
                case "sapling"->Pilot.block(m,target.above()).equals("minecraft:"+plant);
                case "stock"->ownsScreen(m);
                default->false;
            };
            if(!ok){if(age>60)throw new IllegalStateException("未确认目标变化");return false;}
            if(action.equals("stock")){
                var stock=new TreeMap<String,Integer>();
                for(var slot:p.containerMenu.slots)if(slot.container!=p.getInventory()&&slot.hasItem())stock.merge(item(slot.getItem()),slot.getItem().getCount(),Integer::sum);
                String key="箱"+target.getX()+"_"+target.getY()+"_"+target.getZ();
                Atlas.load(m).stock.put(key,stock);Atlas.mark(m,key,target,true);message="登记库存 "+stock.size()+" 类";
            }
            return true;
        }
        if(!original.equals(Pilot.block(m,target)))throw new IllegalStateException("原目标已改变");
        var hit=trace(m,target,Set.of("till","sapling").contains(action));
        if(hit==null&&m.hitResult instanceof BlockHitResult looked&&looked.getType()==HitResult.Type.BLOCK&&looked.getBlockPos().equals(target)
            &&!Set.of("till","sapling").contains(action)&&looked.getLocation().distanceTo(p.getEyePosition())<=p.blockInteractionRange())hit=looked;
        if(hit==null)throw new IllegalStateException("目标不可触及");
        switch(action){
            case "supplybox","orebox","foodbox","miscbox","frombox","tobox"->{
                if(!s.is(Blocks.CHEST)&&!s.is(Blocks.BARREL))throw new IllegalStateException("请对准普通箱子或木桶");
                String name=switch(action){case "supplybox"->"补给箱";case "orebox"->"矿物箱";case "foodbox"->"食物箱";case "miscbox"->"杂物箱";case "frombox"->"出货箱";default->"收货箱";};
                Atlas.mark(m,name,target,true);message="已登记 "+name;return true;
            }
            case "furnace"->{Smelter.authorize(m,target);message="已登记此熔炉";return true;}
            case "open","close"->{
                if(!(s.getBlock() instanceof DoorBlock door&&door.type().canOpenByHand()||s.getBlock() instanceof FenceGateBlock)
                    ||s.getValue(BlockStateProperties.POWERED)||m.level.hasNeighborSignal(target))throw new IllegalStateException("不操作铁门或接电的门");
                if(s.getValue(BlockStateProperties.OPEN)==action.equals("open"))return true;
                if(!m.level.getEntitiesOfClass(Animal.class,new AABB(target).inflate(6)).isEmpty())throw new IllegalStateException("门边有动物，不改变围栏");
            }
            case "stock"->{if(!s.is(Blocks.CHEST)&&!s.is(Blocks.BARREL)&&!s.is(Blocks.ENDER_CHEST)&&!(s.getBlock() instanceof ShulkerBoxBlock))throw new IllegalStateException("请对准箱子或木桶");opened=true;}
            case "honey"->{
                if(!s.hasProperty(BeehiveBlock.HONEY_LEVEL)||s.getValue(BeehiveBlock.HONEY_LEVEL)!=5||!CampfireBlock.isSmokeyPos(m.level,target))
                    throw new IllegalStateException("蜂蜜未满或缺少有效营火烟雾");
                if(!Combat.equip(m,"glass_bottle"))return false;before=Workshop.count(m,"honey_bottle");
            }
            case "sapling"->{
                if(!s.is(Blocks.DIRT)&&!s.is(Blocks.GRASS_BLOCK)||!m.level.getBlockState(target.above()).isAir())throw new IllegalStateException("请对准空旷的泥土上表面");
                plant=item(p.getMainHandItem());if(!plant.endsWith("_sapling")||Workshop.usable(m,plant)<1)throw new IllegalStateException("请手持普通树苗");
            }
            case "till"->{
                if(!s.is(Blocks.DIRT)&&!s.is(Blocks.GRASS_BLOCK)||!m.level.getBlockState(target.above()).isAir())throw new IllegalStateException("请对准空旷泥土");
                boolean water=false;for(var b:BlockPos.withinManhattan(target,4,0,4))if(m.level.getBlockState(b).is(Blocks.WATER)){water=true;break;}
                if(!water)throw new IllegalStateException("4 格内没有可用水源");
                if(ProtectedStacks.locked(p.getMainHandItem())||!item(p.getMainHandItem()).endsWith("_hoe")||Vitals.worn(p.getMainHandItem()))throw new IllegalStateException("请手持可用的锄头");
            }
            case "circuit"->{
                var wire=new ArrayDeque<BlockPos>();var seen=new HashSet<BlockPos>();var points=new ArrayList<Object>();wire.add(target);
                while(!wire.isEmpty()&&points.size()<96){
                    var b=wire.removeFirst();if(!seen.add(b)||!m.level.isLoaded(b))continue;
                    var state=m.level.getBlockState(b);
                    if(!b.equals(target)&&!state.isSignalSource()&&!state.is(Blocks.REDSTONE_WIRE))continue;
                    var power=state.hasProperty(RedStoneWireBlock.POWER)?state.getValue(RedStoneWireBlock.POWER):m.level.getBestNeighborSignal(b);
                    var component=new TreeMap<String,Object>();
                    component.put("offset",b.subtract(target).toShortString());component.put("block",Pilot.block(m,b));component.put("signal",power);
                    if(state.hasProperty(BlockStateProperties.HORIZONTAL_FACING))component.put("facing",state.getValue(BlockStateProperties.HORIZONTAL_FACING).getName());
                    if(state.hasProperty(BlockStateProperties.DELAY))component.put("delay",state.getValue(BlockStateProperties.DELAY));
                    if(state.hasProperty(BlockStateProperties.POWERED))component.put("powered",state.getValue(BlockStateProperties.POWERED));
                    if(power==0&&m.level.hasNeighborSignal(b))component.put("inspect","邻格有输入，检查方向、锁定和连接");
                    points.add(component);
                    for(var side:Direction.values())wire.add(b.relative(side));
                }
                Journal.save(Journal.project(Journal.world(m)).resolve("circuit.json"),points);
                message="已记录 "+points.size()+" 个元件 · 相邻输入 "+m.level.getBestNeighborSignal(target);return true;
            }
            default->throw new IllegalStateException("不支持此交互");
        }
        use(m,hit);issued=true;wait=7;message="核对方块变化";return false;
    }
}
