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
    public String status(){return message+" · "+i+"/"+site.pieces.size();}
    public void cancel(Minecraft m){if(nav!=null)nav.cancel(m);}
    static BlockHitResult support(Minecraft m,BlockPos q){
        var p=m.player;
        for(Direction side:Direction.values()){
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
        if(nav!=null){if(nav.tick(m)){nav=null;delay=4;}return false;}
        if(i>=site.pieces.size()){
            for(int j=0;j<160&&verified<site.pieces.size();j++){
                var v=site.pieces.get(verified++);if(!m.level.getBlockState(v.pos()).is(v.block()))throw new IllegalStateException("缺块 "+v.pos().toShortString());
            }
            return verified==site.pieces.size();
        }
        var piece=site.pieces.get(i);var q=piece.pos();var state=m.level.getBlockState(q);
        if(state.is(piece.block())){site.placed(i++);tries=0;return false;}
        if(!state.isAir()||!m.level.isLoaded(q)||Atlas.forbidden(q))throw new IllegalStateException("场地已变化 "+q.toShortString());
        String id=net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(piece.block()).getPath();
        if(Workshop.usable(m,id)<1)throw new IllegalStateException("缺少 "+id+"，进度已保留");
        var hit=support(m,q);
        if(hit==null||m.player.getBoundingBox().intersects(new AABB(q))){
            if(tries++>=3)throw new IllegalStateException("请补充安全脚手架或可见支撑 "+q.toShortString());
            var grid=new Navigator.Terrain(m.level);
            for(var v:BlockPos.withinManhattan(q,3,3,3)){
                if(v.distSqr(q)<2||v.distSqr(q)>12||v.equals(m.player.blockPosition())||!grid.stand(v))continue;
                nav=new Navigator(v.immutable(),0);message="寻找施工站位";return false;
            }
            throw new IllegalStateException("没有安全站位");
        }
        if(!Combat.equip(m,id))return false;
        if(!m.player.getMainHandItem().getComponentsPatch().isEmpty())throw new IllegalStateException("请使用普通建材");
        SurvivalHands.use(m,hit);delay=6;message="核实 "+id;
        if(++tries>5)throw new IllegalStateException("未获放置确认");return false;
    }
}
