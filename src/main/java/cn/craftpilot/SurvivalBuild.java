package cn.craftpilot;
import net.minecraft.client.Minecraft;
import net.minecraft.core.*;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.*;
import java.util.*;

final class SurvivalBuild implements RunStep {
    final Site site;int i,delay,tries,verified,stage;Navigator nav;
    String message="核对建筑材料";
    SurvivalBuild(Site s){site=s;site.resetSurvey();}
    private ScaffoldPlan stairs;
    private int waiting=-1,previous;
    private final Set<BlockPos> visited=new HashSet<>();
    public boolean mining(){return stairs!=null&&stairs.mining();}
    static boolean equip(Minecraft m,String id){
        var inv=m.player.getInventory();
        if(SurvivalHands.item(m.player.getMainHandItem()).equals(id)&&!ProtectedStacks.locked(m.player.getMainHandItem())&&m.player.getMainHandItem().getComponentsPatch().isEmpty())return true;
        for(int j=0;j<9;j++){
            var s=inv.getItem(j);if(SurvivalHands.item(s).equals(id)&&!ProtectedStacks.locked(s)&&s.getComponentsPatch().isEmpty()){inv.setSelectedSlot(j);return false;}
        }
        int slot=-1;
        for(int j=0;j<9;j++)if(!Control.cfg.protectedSlots.contains(j)&&!ProtectedStacks.held(inv.getItem(j))){slot=j;if(inv.getItem(j).isEmpty())break;}
        if(slot<0)throw new IllegalStateException("快捷栏均已受保护");
        Workshop.equipPlain(id,slot+1).tick(m);return false;
    }
    public String status(){return message+" · "+i+"/"+site.pieces.size();}
    public void cancel(Minecraft m){if(nav!=null)nav.cancel(m);if(stairs!=null)stairs.cancel(m);if(m.player!=null&&m.level!=null&&site.surveyed())site.saveShortage(m);}
    static BlockHitResult support(Minecraft m,BlockPos q){return support(m,q,null);}
    static BlockHitResult support(Minecraft m,BlockPos q,Direction.Axis axis){
        var p=m.player;
        for(Direction side:Direction.values()){
            if(axis!=null&&side.getAxis()!=axis)continue;
            var b=q.relative(side.getOpposite());var s=m.level.getBlockState(b);
            if(!s.isFaceSturdy(m.level,b,side)||s.hasBlockEntity()||!s.getFluidState().isEmpty())continue;
            var end=Vec3.atCenterOf(b).relative(side,.499);
            if(p.getEyePosition().distanceTo(end)>p.blockInteractionRange()-.1)continue;
            var h=m.level.clip(new ClipContext(p.getEyePosition(),end,ClipContext.Block.OUTLINE,ClipContext.Fluid.NONE,p));
            if(h.getType()==HitResult.Type.BLOCK&&h.getBlockPos().equals(b)&&h.getDirection()==side)return h;
        }
        return null;
    }
    public boolean tick(Minecraft m){
        if(m.player.isCreative()||Combat.threat(m)||m.player.getHealth()<12)throw new IllegalStateException("生存施工暂停，请先保证安全");
        if(delay-->0)return false;
        if(stage==0){
            site.survey(m);message=site.surveyLine();if(message.startsWith("勘察"))return false;
            if(!site.clear())throw new IllegalStateException(message);
            stage=1;
        }
        if(stairs!=null&&!stairs.ready()){
            boolean done=stairs.tick(m);message=stairs.status();
            if(done&&!stairs.ready()){stairs.cancel(m);stairs=null;tries=0;}return false;
        }
        if(nav!=null){if(nav.tick(m)){nav.cancel(m);nav=null;delay=4;}return false;}
        if(i>=site.pieces.size()){
            for(int j=0;j<160&&verified<site.pieces.size();j++){
                var v=site.pieces.get(verified++);if(!v.matches(m.level.getBlockState(v.pos())))throw new IllegalStateException("缺块 "+v.pos().toShortString());
            }
            return verified==site.pieces.size();
        }
        var piece=site.pieces.get(i);var q=piece.pos();var state=m.level.getBlockState(q);
        if(!m.level.isLoaded(q)||!m.level.getWorldBorder().isWithinBounds(q))throw new IllegalStateException("施工位置尚未加载");
        if(piece.matches(state)){
            if(waiting==i&&Workshop.count(m,net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(piece.block()).getPath())>=previous)
                throw new IllegalStateException("方块已出现，但材料消耗未确认");
            waiting=-1;site.placed(i++);tries=0;visited.clear();
            if(stairs!=null)stairs.descend();
            return false;
        }
        if(waiting==i)throw new IllegalStateException("上次放置尚未核实，已停止重复点击");
        if(!state.isAir()||!m.level.isLoaded(q)||Atlas.forbidden(q))throw new IllegalStateException("场地已变化 "+q.toShortString());
        String id=net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(piece.block()).getPath();
        if(Workshop.usable(m,id)<1)throw new IllegalStateException("缺少 "+id+" · "+q.toShortString()+" · 蓝图可按清单备料");
        var hit=support(m,q,piece.axis());
        if(hit==null||m.player.getBoundingBox().intersects(new AABB(q))){
            if(stairs!=null)throw new IllegalStateException("高处目标仍不可见，保留阶梯以防坠落");
            var grid=new Navigator.Terrain(m.level);
            for(var v:BlockPos.withinManhattan(q,3,3,3)){
                if(tries>=4)break;
                if(v.distSqr(q)<2||v.distSqr(q)>12||v.equals(m.player.blockPosition())||!grid.stand(v)||!visited.add(v.immutable()))continue;
                tries++;
                nav=new Navigator(v.immutable(),0);message="寻找施工站位";return false;
            }
            if(site.useStairs&&(stairs=ScaffoldPlan.plan(m,site,q))!=null){message="准备临时阶梯";return false;}
            throw new IllegalStateException("没有安全站位，请在蓝图启用临时阶梯并备泥土 "+q.toShortString());
        }
        if(!equip(m,id))return false;
        if(!m.player.getMainHandItem().getComponentsPatch().isEmpty())throw new IllegalStateException("请使用普通建材");
        previous=Workshop.count(m,id);waiting=i;SurvivalHands.use(m,hit);delay=8;message="核实 "+id;return false;
    }
}
