package cn.craftpilot;
import com.google.gson.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.*;
import java.util.*;

final class Sense {
    private static final Gson JSON=new Gson();
    static boolean solo(Minecraft m) {
        return m.getSingleplayerServer()!=null && !m.getSingleplayerServer().isPublished();
    }
    static BlockHitResult mineHit(Minecraft m,BlockPos q){
        var p=m.player;
        if(!solo(m) || q.equals(p.blockPosition().below()) || p.getBoundingBox().intersects(new AABB(q)))return null;
        var s=m.level.getBlockState(q);
        if(s.hasBlockEntity() || !Pilot.block(m,q).matches("minecraft:([a-z_]+_log|[a-z_]+_leaves|dirt|grass_block|stone|sand|gravel|clay|coal_ore)"))return null;
        Vec3 eye=p.getEyePosition(),end=Vec3.atCenterOf(q);
        if(eye.distanceTo(end)>p.blockInteractionRange())return null;
        var hit=m.level.clip(new ClipContext(eye,end,ClipContext.Block.OUTLINE,ClipContext.Fluid.NONE,p));
        if(hit.getType()!=HitResult.Type.BLOCK || !hit.getBlockPos().equals(q))return null;
        for(Direction d:Direction.values()){
            if(!m.level.getFluidState(q.relative(d)).isEmpty())return null;
        }
        return hit;
    }
    static void enrich(Minecraft m,JsonObject o,boolean mining){
        var p=m.player;
        var base=p.blockPosition();
        o.addProperty("daylight",m.level.isBrightOutside());
        o.addProperty("rain",m.level.isRaining());
        o.addProperty("inWater",p.isInWater());
        o.addProperty("miningAllowed",mining && solo(m));
        var bag=new TreeMap<String,Integer>();
        for(int i=0;i<36;i++){
            var item=p.getInventory().getItem(i);
            if(!item.isEmpty())bag.merge(BuiltInRegistries.ITEM.getKey(item.getItem()).toString(),item.getCount(),Integer::sum);
        }
        o.add("inventoryTotals",JSON.toJsonTree(bag));
        List<Object> seen=new ArrayList<>();
        var nearby=m.level.getEntities(p,p.getBoundingBox().inflate(12),e->!(e instanceof Player) && e.isAlive() && !e.isInvisibleTo(p));
        nearby.sort(Comparator.comparingDouble(e->p.distanceToSqr(e)));
        for(var entity:nearby){
            if(!p.hasLineOfSight(entity))continue;
            var rel=entity.blockPosition().subtract(base);
            String id=entity instanceof ItemEntity drop ? "drop:"+BuiltInRegistries.ITEM.getKey(drop.getItem().getItem())
                : BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString();
            seen.add(List.of(id,rel.getX(),rel.getY(),rel.getZ()));
            if(seen.size()==10)break;
        }
        o.add("entities_id_x_y_z",JSON.toJsonTree(seen));
        List<Object> blocks=new ArrayList<>();
        if(mining && solo(m)){
            for(BlockPos q:BlockPos.withinManhattan(base,3,3,3)){
                var r=q.subtract(base);
                if(r.getY() < -1 || mineHit(m,q)==null)continue;
                blocks.add(List.of(r.getX(),r.getY(),r.getZ(),Pilot.block(m,q)));
                if(blocks.size()==12)break;
            }
        }
        o.add("mineable",JSON.toJsonTree(blocks));
    }
}
