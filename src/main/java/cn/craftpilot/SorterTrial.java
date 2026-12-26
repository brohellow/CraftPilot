package cn.craftpilot;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import static net.minecraft.world.level.block.Blocks.*;

/** Explicit creative-only single-item probe. Existing deposits are never removed. */
final class SorterTrial implements RunStep {
    private final FacilityCheck.Unit u;
    private final String world;
    private final ItemStack sample;
    private volatile boolean cancelled;
    private CompletableFuture<Reading> request;
    private record Reading(int input,int target,int bypass,int stock,String message){}
    private int ticks;
    private Reading baseline;
    private String status="检查分类仓进料、过滤和出料";
    SorterTrial(Minecraft m,FacilityCheck.Unit unit){
        u=unit;world=Journal.world(m);
        var held=m.player.getMainHandItem();
        if(!Sense.solo(m)||!m.player.isCreative()||u.kind()!=9||held.isEmpty()||held.getMaxStackSize()!=64||
            !held.getComponentsPatch().isEmpty()||ProtectedStacks.locked(held))
            throw new IllegalStateException("单人创造模式，请手持一组可堆叠64的普通过滤目标");
        sample=held.copyWithCount(1);
    }
    public String status(){return status;}
    public void cancel(Minecraft m){cancelled=true;if(request!=null)request.cancel(false);}
    private Container container(ServerLevel w,BlockPos pos,boolean barrel){
        if(!w.isLoaded(pos)||!w.getBlockState(pos).is(barrel?BARREL:HOPPER)||!(w.getBlockEntity(pos) instanceof Container c))
            throw new IllegalStateException("分类仓部件发生变化");
        return c;
    }
    private boolean same(ItemStack s){return !s.isEmpty()&&ItemStack.isSameItemSameComponents(s,sample);}
    private int count(Container c){
        int n=0;
        for(int i=0;i<c.getContainerSize();i++)if(same(c.getItem(i)))n+=c.getItem(i).getCount();
        return n;
    }
    private boolean room(Container c){
        for(int i=0;i<c.getContainerSize();i++){
            var stack=c.getItem(i);
            if(stack.isEmpty()||same(stack)&&stack.getCount()<stack.getMaxStackSize())return true;
        }
        return false;
    }
    private Reading inspect(ServerLevel w,boolean insert){
        var in=container(w,u.point(0,5,0),true);
        var feed=container(w,u.point(0,4,0),false);
        var filter=container(w,u.point(0,3,0),false);
        var drain=container(w,u.point(0,2,0),false);
        var target=container(w,u.point(0,1,0),true);
        var bypass=container(w,u.point(-1,4,0),true);
        if(!same(filter.getItem(0)))throw new IllegalStateException("请手持与过滤漏斗首格相同的普通物品");
        for(int i=1;i<5;i++){
            var filler=filter.getItem(i);
            if(filler.getCount()!=1||filler.getMaxStackSize()!=64||same(filler))throw new IllegalStateException("请先设置四格独立占位物");
        }
        int stock=filter.getItem(0).getCount();
        var r=new Reading(count(in)+count(feed)+count(drain),count(target),count(bypass),stock,"");
        if(insert){
            if(!in.isEmpty()||!feed.isEmpty()||!drain.isEmpty()||stock!=41||!room(target)||!room(bypass))
                throw new IllegalStateException("需空进料、空过渡漏斗、41个过滤料和可用出料空间");
            if(cancelled)throw new IllegalStateException("已取消");
            in.setItem(0,sample.copy());in.setChanged();
        }
        return r;
    }
    public boolean tick(Minecraft m){
        if(++ticks>140||!Sense.solo(m)||!m.player.isCreative()||!world.equals(Journal.world(m))||
            m.player.blockPosition().distSqr(u.point(0,0,0))>256||!same(m.player.getMainHandItem()))
            throw new IllegalStateException("试投条件变化，未追加物品");
        if(request!=null){
            if(!request.isDone())return false;
            Reading r;
            try{r=request.join();}catch(Exception e){throw new IllegalStateException(e.getCause() instanceof IllegalStateException ee?ee.getMessage():"读取分类仓失败");}
            request=null;
            if(baseline==null){baseline=r;status="已试投一件，核对命中和旁路";return false;}
            int hit=r.target-baseline.target,other=r.bypass-baseline.bypass;
            if(ticks<100&&hit==0&&other==0)return false;
            var msg="命中变化 "+hit+" · 旁路变化 "+other+" · 过滤库存 "+r.stock+" · 在途 "+r.input;
            Journal.save(Journal.project(world).resolve("facility-check.json"),List.of("单件试投 · "+SurvivalHands.item(sample),msg));
            if(Pilot.job!=null)Pilot.job.event("sorterProbe",msg);
            if(hit!=1||other!=0||r.stock!=41||r.input!=0)throw new IllegalStateException(msg+" · 停止扩量");
            status=msg;return true;
        }
        if(baseline!=null&&ticks%8!=0)return false;
        for(int y=1;y<=5;y++)if(Atlas.forbidden(u.point(0,y,0)))throw new IllegalStateException("分类仓在禁区内");
        if(Atlas.forbidden(u.point(-1,4,0)))throw new IllegalStateException("旁路在禁区内");
        var server=m.getSingleplayerServer();var dim=m.level.dimension();var id=m.player.getUUID();boolean insert=baseline==null;
        request=server.submit(()->{
            var w=server.getLevel(dim);var p=server.getPlayerList().getPlayer(id);
            if(cancelled||w==null||server.isPublished()||p==null||p.level()!=w||!p.isCreative()||!same(p.getMainHandItem())||p.blockPosition().distSqr(u.point(0,0,0))>256)
                throw new IllegalStateException("试投现场已变化");
            return inspect(w,insert);
        });
        return false;
    }
}
