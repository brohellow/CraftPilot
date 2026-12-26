package cn.craftpilot;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.InteractionHand;
import static cn.craftpilot.SurvivalHands.*;

/** The farm centre stays fixed. A single scan is split across ticks and work is only queued for mature plants. */
final class Rotation implements RunStep {
    private int tick,done,cycle,delay;
    private RunStep next;
    private BlockPos center;
    private Iterator<BlockPos> scan;
    private final int rounds;
    private final Map<String,BlockPos> work=new LinkedHashMap<>();
    private final Set<String> missing=new TreeSet<>();
    private final Map<String,Integer> harvested=new TreeMap<>();
    private static final Map<Block,String> extras=Map.of(Blocks.SUGAR_CANE,"sugar_cane",Blocks.BAMBOO,"bamboo",Blocks.MELON,"melon",Blocks.PUMPKIN,"pumpkin");
    Rotation(){this(4);}
    Rotation(int rounds){this.rounds=Math.clamp(rounds,1,4);}
    public String status(){
        if(next!=null)return next.status();
        return "巡田 "+cycle+"/"+rounds+" 轮 · 已处理 "+done+" 处"+(missing.isEmpty()?"":" · 缺种子 "+missing);
    }
    public void cancel(Minecraft m){if(next!=null)next.cancel(m);}
    public boolean mining(){return next!=null&&next.mining();}
    private static boolean harvestable(Minecraft m,BlockPos q,String id){
        if(!m.level.isLoaded(q)||Atlas.forbidden(q))return false;
        var block=m.level.getBlockState(q).getBlock();
        if(!id.equals(extras.get(block)))return false;
        if(block==Blocks.BAMBOO||block==Blocks.SUGAR_CANE){
            if(!m.level.getBlockState(q.below()).is(block)||m.level.getBlockState(q.below(2)).is(block))return false;
            if(!m.level.getBlockState(q.above()).is(block))return false;
            int max=block==Blocks.BAMBOO?16:3;
            for(int i=1;i<=max;i++){
                var v=q.above(i);if(!m.level.isLoaded(v)||Atlas.forbidden(v))return false;
                if(!m.level.getBlockState(v).is(block))return m.level.getBlockState(v).isAir();
            }
            return false;
        }
        for(var side:Direction.Plane.HORIZONTAL){
            var stem=m.level.getBlockState(q.relative(side));
            if(stem.is(block==Blocks.MELON?Blocks.ATTACHED_MELON_STEM:Blocks.ATTACHED_PUMPKIN_STEM)
                &&stem.getValue(BlockStateProperties.HORIZONTAL_FACING)==side.getOpposite())return true;
        }
        return false;
    }
    private static final class Fruit implements RunStep {
        final String id;final BlockPos q;
        Navigator nav;int ticks;boolean started;
        Fruit(String id,BlockPos q){this.id=id;this.q=q;}
        public String status(){return "收获 "+id+" · 保留根部或瓜茎";}
        public boolean mining(){return started;}
        public void cancel(Minecraft m){if(nav!=null)nav.cancel(m);if(started&&m.gameMode!=null)m.gameMode.stopDestroyBlock();}
        public boolean tick(Minecraft m){
            if(++ticks>220||m.player.isCreative()||Combat.threat(m)||Atlas.forbidden(q))throw new IllegalStateException("收获中断，请检查田地安全");
            if(nav!=null){if(nav.tick(m)){nav.cancel(m);nav=null;}return false;}
            var state=m.level.getBlockState(q);
            if(started&&state.isAir()){
                if((id.equals("bamboo")||id.equals("sugar_cane"))&&!id.equals(extras.get(m.level.getBlockState(q.below()).getBlock())))
                    throw new IllegalStateException("未确认根部保留");
                m.gameMode.stopDestroyBlock();started=false;
                if(Pilot.job!=null)Pilot.job.event("harvest",Map.of("kind",id,"rootPreserved",true));return true;
            }
            if(!harvestable(m,q,id))throw new IllegalStateException("作物或相邻茎状态变化，停止收获");
            var h=trace(m,q,false);
            if(h==null){if(started||ticks>160)throw new IllegalStateException("无法安全触及作物");nav=new Navigator(q,2);return false;}
            if(!m.player.onGround()||m.player.isUsingItem())return false;
            if(ProtectedStacks.held(m.player.getMainHandItem())||m.player.getMainHandItem().isDamageableItem()){
                int empty=-1;for(int i=0;i<9;i++)if(m.player.getInventory().getItem(i).isEmpty()){empty=i;break;}
                if(empty<0)throw new IllegalStateException("请留一个空快捷栏格用于收获");m.player.getInventory().setSelectedSlot(empty);return false;
            }
            face(m,h);
            if(started)m.gameMode.continueDestroyBlock(q,h.getDirection());
            else{m.gameMode.startDestroyBlock(q,h.getDirection());started=true;}
            m.player.swing(InteractionHand.MAIN_HAND);return false;
        }
    }
    public boolean tick(Minecraft m){
        if(++tick>7200||m.player.isCreative()||Combat.threat(m))throw new IllegalStateException("巡田已暂停");
        if(center==null)center=m.player.blockPosition().immutable();
        if(m.player.blockPosition().distSqr(center)>18*18)throw new IllegalStateException("已离开登记农场范围");
        if(next!=null){
            if(!next.tick(m))return false;
            String id=next instanceof Fruit f?f.id:((FarmWork)next).id;
            next.cancel(m);next=null;done++;harvested.merge(id,1,Integer::sum);delay=6;return false;
        }
        if(delay-->0)return false;
        if(scan==null&&work.isEmpty()){
            if(cycle>=rounds){
                if(Pilot.job!=null)Pilot.job.event("farmRotation",Map.of("rounds",cycle,"harvested",harvested,"missing",missing));return true;
            }
            cycle++;scan=BlockPos.withinManhattan(center,10,3,10).iterator();
        }
        if(scan!=null){
            for(int i=0;i<112&&scan.hasNext();i++){
                var q=scan.next();if(!m.level.isLoaded(q)||Atlas.forbidden(q))continue;
                var s=m.level.getBlockState(q);var id=extras.get(s.getBlock());
                if(id!=null){
                    if(!work.containsKey(id)&&harvestable(m,q,id))work.put(id,q.immutable());
                    continue;
                }
                if(!(s.getBlock() instanceof CropBlock)&&!s.is(Blocks.NETHER_WART))continue;
                for(var e:FarmWork.crop.entrySet())if(s.is(e.getValue())&&!work.containsKey(e.getKey())){
                    if((s.getBlock() instanceof CropBlock c?c.isMaxAge(s):s.getValue(NetherWartBlock.AGE)==3))work.put(e.getKey(),q.immutable());
                    break;
                }
            }
            if(!scan.hasNext()){scan=null;if(work.isEmpty())cycle=rounds;}
            return false;
        }
        var it=work.entrySet().iterator();var task=it.next();String id=task.getKey();var q=task.getValue();it.remove();
        if(!m.level.isLoaded(q)||Atlas.forbidden(q))return false;
        if(FarmWork.seed.containsKey(id)){
            String seed=FarmWork.seed.get(id);
            if(Workshop.usable(m,seed)<1){missing.add(seed);return false;}
            var crop=new FarmWork(id,1);
            if(!crop.mature(m.level.getBlockState(q)))return false;
            crop.q=q;if(trace(m,q,false)==null)crop.nav=new Navigator(q,2);
            next=crop;
        }else if(harvestable(m,q,id))next=new Fruit(id,q);
        return false;
    }
}
