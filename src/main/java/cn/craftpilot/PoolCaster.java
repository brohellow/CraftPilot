package cn.craftpilot;

import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.*;
import static cn.craftpilot.SurvivalHands.*;

/**
 * Fill a bucket from a renewable source, or cool a shallow pool from an elevated dry bank.
 * Uses the bucket's own first-person ray, and verifies both liquid and inventory changes.
 */
final class PoolCaster implements RunStep {
    private static final Set<Block> BANK=Set.of(Blocks.STONE,Blocks.GRASS_BLOCK,Blocks.DIRT,Blocks.GRAVEL,
        Blocks.DEEPSLATE,Blocks.ANDESITE,Blocks.GRANITE,Blocks.DIORITE,Blocks.SAND,Blocks.COARSE_DIRT,
        Blocks.TUFF,Blocks.CLAY,Blocks.SANDSTONE,Blocks.OBSIDIAN);
    private record Site(BlockPos stand,BlockPos source,BlockPos lava) {}
    private final boolean cast;
    private final Set<BlockPos> rejected=new HashSet<>();
    private Navigator nav;
    private Workshop equip;
    private Site water,pool;
    private int ticks,delay,wait,stage;
    private String message="寻找可安全取水的岸边";
    private boolean aimed,sent;
    PoolCaster(){this(false);}
    private PoolCaster(boolean cast){this.cast=cast;}
    public String status(){return message;}
    public void cancel(Minecraft m){
        if(nav!=null)nav.cancel(m);
        if(equip!=null)equip.cancel(m);
    }
    static PoolCaster optional(Minecraft m) {
        if(m.level.dimension()!=Level.OVERWORLD || (Workshop.count(m,"water_bucket")==0 && Workshop.count(m,"bucket")==0))return null;
        var task=new PoolCaster(true);
        task.pool=task.bank(m);
        if(task.pool==null)return null;
        if(Workshop.count(m,"water_bucket")==0 && (task.water=task.spring(m))==null)return null;
        return task;
    }
    private static boolean source(Minecraft m,BlockPos q,Block liquid) {
        return m.level.isLoaded(q) && m.level.getBlockState(q).is(liquid) && m.level.getFluidState(q).isSource();
    }
    private static BlockHitResult aim(Minecraft m,Vec3 eye,BlockPos src,boolean pour) {
        BlockPos q=pour?src.below():src;
        Vec3 point=Vec3.atCenterOf(q).add(0,pour?.495:.2,0);
        if(eye.distanceTo(point)>m.player.blockInteractionRange()-.05)return null;
        var hit=m.level.clip(new ClipContext(eye,point,ClipContext.Block.OUTLINE,
            pour?ClipContext.Fluid.NONE:ClipContext.Fluid.SOURCE_ONLY,m.player));
        if(hit.getType()!=HitResult.Type.BLOCK || !hit.getBlockPos().equals(q)
            || (pour && hit.getDirection()!=Direction.UP))return null;
        return hit;
    }
    private static Vec3 eye(BlockPos feet){return Vec3.atBottomCenterOf(feet).add(0,1.62,0);}
    private Site spring(Minecraft m) {
        var here=m.player.blockPosition();var grid=new Navigator.Terrain(m.level);
        // Scan dry land first so a large ocean is cheap. Only use sources with two replenishing neighbors.
        for(var feet:BlockPos.withinManhattan(here,30,9,30)) {
            if(rejected.contains(feet) || !m.level.isLoaded(feet) || !grid.stand(feet))continue;
            for(var d:Direction.Plane.HORIZONTAL) {
                var q=feet.relative(d).below();
                if(!source(m,q,Blocks.WATER) || !m.level.getBlockState(q.above()).isAir())continue;
                int neighbors=0;
                for(var side:Direction.Plane.HORIZONTAL)if(source(m,q.relative(side),Blocks.WATER))neighbors++;
                if(neighbors<2 || aim(m,eye(feet),q,false)==null)continue;
                return new Site(feet.immutable(),q,null);
            }
        }
        return null;
    }
    private static boolean naturalBank(Minecraft m,BlockPos q) {
        var state=m.level.getBlockState(q);
        return BANK.contains(state.getBlock()) && state.isCollisionShapeFullBlock(m.level,q)
            && state.getFluidState().isEmpty() && m.level.getWorldBorder().isWithinBounds(q);
    }
    private static boolean clearBank(Minecraft m,BlockPos src) {
        // Avoid washing away player builds, containers, crops, rails, or redstone.
        for(var pos:BlockPos.betweenClosed(src.offset(-6,-1,-6),src.offset(6,0,6))) {
            if(!m.level.isLoaded(pos))return false;
            var state=m.level.getBlockState(pos);
            if(state.hasBlockEntity())return false;
            if(state.isAir() || BANK.contains(state.getBlock()) || state.is(Blocks.LAVA)
                || state.is(Blocks.SHORT_GRASS) || state.is(Blocks.TALL_GRASS) || state.is(Blocks.FIRE))continue;
            if(!state.isCollisionShapeFullBlock(m.level,pos))return false;
        }
        return true;
    }
    private Site bank(Minecraft m) {
        var here=m.player.blockPosition();var grid=new Navigator.Terrain(m.level);
        for(var lava:BlockPos.withinManhattan(here,32,9,32)) {
            if(!source(m,lava,Blocks.LAVA) || !naturalBank(m,lava.below()) || !m.level.getBlockState(lava.above()).isAir())continue;
            for(var d:Direction.Plane.HORIZONTAL) {
                var bank=lava.relative(d);var src=bank.above();
                if(!naturalBank(m,bank) || !m.level.getBlockState(src).isAir() || !m.level.getBlockState(src.above()).isAir())continue;
                for(var feet:BlockPos.withinManhattan(src.above(),2,0,2)) {
                    if(rejected.contains(feet) || !grid.stand(feet) || !naturalBank(m,feet.below())
                        || aim(m,eye(feet),src,true)==null || !clearBank(m,src))continue;
                    return new Site(feet.immutable(),src,lava.immutable());
                }
            }
        }
        return null;
    }
    private boolean walk(Minecraft m,Site site) {
        if(nav==null && !m.player.blockPosition().equals(site.stand))nav=new Navigator(site.stand,0);
        if(nav==null)return m.player.onGround();
        try {
            if(!nav.tick(m)){message+=(stage==0?" · 取水 · ":" · 前往熔岩池 · ")+nav.status();return false;}
            nav=null;return true;
        }catch(IllegalStateException blocked) {
            nav.cancel(m);nav=null;
            if(stage>=2 || rejected.size()>=6)throw blocked;
            rejected.add(site.stand);
            if(stage==0)water=null;else pool=null;
            return false;
        }
    }
    private void useBucket(Minecraft m,Site site,boolean pour) {
        var p=m.player;
        String need=pour?"water_bucket":"bucket";
        if(!item(p.getMainHandItem()).equals(need)) {
            if(Workshop.count(m,need)==0)throw new IllegalStateException("取水或冷却熔岩需要 "+need);
            equip=Workshop.equip(need,7);return;
        }
        if(!p.onGround() || p.isInLava() || p.isInWater() || p.isShiftKeyDown())
            throw new IllegalStateException("水桶操作需要稳定的干燥落脚点");
        if(pour) {
            if(!m.level.getBlockState(site.source).isAir() || !naturalBank(m,site.source.below())
                || !source(m,site.lava,Blocks.LAVA) || !clearBank(m,site.source))
                throw new IllegalStateException("熔岩池岸边发生变化，停止放水");
        }else if(!source(m,site.source,Blocks.WATER))throw new IllegalStateException("取水处已不再是水源");
        var hit=aim(m,p.getEyePosition(),site.source,pour);
        if(hit==null)throw new IllegalStateException("无法看清水桶目标位置");
        face(m,hit);
        if(!aimed){aimed=true;delay=2;return;}
        if(!m.gameMode.useItem(p,InteractionHand.MAIN_HAND).consumesAction())
            throw new IllegalStateException("水桶交互未成功");
        p.swing(InteractionHand.MAIN_HAND);sent=true;aimed=false;delay=5;wait=0;
    }
    public boolean tick(Minecraft m) {
        if(m.level==null || m.player==null || m.gameMode==null || !Sense.solo(m)
            || m.level.dimension()!=Level.OVERWORLD || m.player.isCreative() || m.player.isSpectator())
            throw new IllegalStateException("需要在单人生存主世界操作水桶");
        if(++ticks>3600)throw new IllegalStateException("前往水源或熔岩池超时");
        if(delay>0){delay--;return false;}
        if(equip!=null){if(equip.tick(m))equip=null;return false;}
        if(sent) {
            if(++wait>60)throw new IllegalStateException("未确认水桶与水源变化");
            if(stage==1) {
                if(Workshop.count(m,"bucket")==0 || !source(m,pool.source,Blocks.WATER))return false;
                message="等待水流冷却熔岩";delay=36;stage=2;
            }else {
                if(Workshop.count(m,"water_bucket")==0)return false;
                if(stage==2 && source(m,pool.source,Blocks.WATER))return false;
                if(stage==0)stage=1;
                else {stage=3;delay=46;message="检查熔岩凝固和水流消退";}
            }
            sent=false;wait=0;
        }
        if(stage==0) {
            if(Workshop.count(m,"water_bucket")>0){stage=1;return false;}
            if(Workshop.count(m,"bucket")==0)throw new IllegalStateException("需要一个空铁桶取水");
            message="寻找岸边自然水源";
            if(water==null)water=spring(m);
            if(water==null)throw new IllegalStateException("附近没有可从陆地取水的自然水源");
            if(walk(m,water))useBucket(m,water,false);
            return false;
        }
        if(!cast){message="已取得一桶水";return true;}
        if(delay>0)return false;
        if(stage==3) {
            if(!m.level.getBlockState(pool.lava).is(Blocks.OBSIDIAN))
                throw new IllegalStateException("水已回收，浅熔岩池未生成可确认的黑曜石");
            if(!m.level.getFluidState(pool.lava.above()).isEmpty() && ++wait<=100)return false;
            message="已确认黑曜石并收回水桶";return true;
        }
        message=stage==1?"准备在浅熔岩池岸边放水":"回收岸边水源";
        if(pool==null)pool=bank(m);
        if(pool==null)throw new IllegalStateException("没有安全的浅熔岩池岸边");
        if(walk(m,pool))useBucket(m,pool,stage==1);
        return false;
    }
}
