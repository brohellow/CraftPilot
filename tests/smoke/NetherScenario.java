package cn.craftpilot;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.core.*;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.monster.Blaze;
import net.minecraft.world.item.*;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.structure.BuiltinStructures;

/** Test-only fixture. Locate a real generated fortress and supply a kit; never insert rods or spawn mobs.
 * The actual player controller gets NO location hints and must acquire a real drop. */
final class NetherScenario {
    private static int phase,wait;
    private static CompletableFuture<BlockPos> setup;
    private static String last="";
    private static BlockPos arrival;
    private static BlockPos staging(ServerLevel world){
        var f=world.registryAccess().lookupOrThrow(Registries.STRUCTURE).getOrThrow(BuiltinStructures.FORTRESS);
        var locate=world.getChunkSource().getGenerator().findNearestMapStructure(world,HolderSet.direct(List.of(f)),new BlockPos(0,64,0),40,false);
        if(locate==null)throw new IllegalStateException("No generated fortress");
        var pos=locate.getFirst();
        var start=world.getChunk(pos.getX()>>4,pos.getZ()>>4).getStartForStructure(f.value());
        if(start==null)throw new IllegalStateException("No structure at "+pos);
        BlockPos spawner=null;
        for(var piece:start.getPieces()){
            if(!piece.getClass().getSimpleName().equals("MonsterThrone"))continue;
            var center=piece.getBoundingBox().getCenter();
            for(var q:BlockPos.withinManhattan(center,6,5,6))if(world.getBlockState(q).is(Blocks.SPAWNER)){
                spawner=q.immutable();break;
            }
            if(spawner!=null)break;
        }
        if(spawner==null)throw new IllegalStateException("Fortress lacks spawner");
        var candidates=new ArrayList<BlockPos>();
        for(var piece:start.getPieces()){
            BlockPos center=piece.getBoundingBox().getCenter();
            if(center.distSqr(spawner)>60*60 || center.distSqr(spawner)<24*24)continue;
            for(var q:BlockPos.withinManhattan(center,2,6,2)){
                if(world.getBlockState(q.below()).is(Blocks.NETHER_BRICKS)&&world.getBlockState(q).isAir()
                    &&world.getBlockState(q.above()).isAir()&&world.getBlockState(q.above(2)).isAir()){
                    candidates.add(q.immutable());break;
                }
            }
        }
        BlockPos target=spawner;
        BlockPos spawn=candidates.stream().min(Comparator.comparingDouble(q->Math.abs(Math.sqrt(q.distSqr(target))-36)))
            .orElseThrow(()->new IllegalStateException("No safe fortress start"));
        RunTest.log("NETHER FIXTURE natural spawner "+spawner.toShortString()+" player start "+spawn.toShortString()+" range="+Math.sqrt(spawn.distSqr(spawner)));
        return spawn;
    }
    static void advance(Minecraft m){
        if(!Boolean.getBoolean("pilot.sandbox") || !m.gameDirectory.getAbsolutePath().contains("pilot-sandbox-")||!Sense.solo(m))
            throw new IllegalStateException("NetherScenario requires sandbox");
        var p=m.player;
        var server=m.getSingleplayerServer();
        var uuid=p.getUUID();
        boolean round=RunTest.mode.equals("roundtrip");
        if(phase==0){
            if(m.gui.screen()!=null || m.gui.overlay()!=null || !p.onGround())return;
            if(m.level.dimension()!=Level.OVERWORLD || !p.getInventory().isEmpty())throw new IllegalStateException("not empty");
            setup=server.submit(()->{
                var user=server.getPlayerList().getPlayer(uuid);
                if(round){
                    for(var item:List.of(Items.OBSIDIAN,Items.COBBLESTONE,Items.FLINT_AND_STEEL,Items.DIAMOND_PICKAXE))
                        user.getInventory().add(new ItemStack(item,Math.min(item.getDefaultMaxStackSize(),32)));
                    return user.blockPosition();
                }
                var level=server.getLevel(Level.NETHER);var spawn=staging(level);
                user.setItemSlot(EquipmentSlot.HEAD,new ItemStack(Items.IRON_HELMET));
                user.setItemSlot(EquipmentSlot.CHEST,new ItemStack(Items.IRON_CHESTPLATE));
                user.setItemSlot(EquipmentSlot.LEGS,new ItemStack(Items.IRON_LEGGINGS));
                user.setItemSlot(EquipmentSlot.FEET,new ItemStack(Items.IRON_BOOTS));
                for(var item:List.of(Items.IRON_SWORD,Items.BOW,Items.DIAMOND_PICKAXE))user.getInventory().add(new ItemStack(item));
                for(var item:List.of(Items.COBBLESTONE,Items.ARROW))user.getInventory().add(new ItemStack(item,64));
                user.getInventory().add(new ItemStack(Items.COOKED_BEEF,18));
                user.teleportTo(level,spawn.getX()+.5,spawn.getY(),spawn.getZ()+.5,Set.of(),90f,30f,true);
                return spawn;
            });
            phase++;return;
        }
        if(!setup.isDone())return;
        var spawn=setup.join();
        if(phase==1){
            if(m.gui.screen()!=null||!p.onGround()||(!round&&m.level.dimension()!=Level.NETHER)||++wait<25)return;
            if(round)RunTest.exercise=new GateRoute("nether");
            else{
                if(Workshop.count(m,"blaze_rod")!=0)throw new IllegalStateException("unexpected rod");
                Pilot.survive(m);
            }
            phase++;RunTest.log("NETHER start "+p.blockPosition().toShortString()+" "+RunTest.bag(m));return;
        }
        if(round){
            if(m.gui.screen()!=null)return;
            if(phase==2 && m.level.dimension()==Level.NETHER && p.onGround()){
                RunTest.exercise.cancel(m);
                arrival=p.blockPosition();RunTest.exercise=new GateRoute("home",arrival);
                RunTest.log("NETHER reached "+arrival.toShortString()+" traversing back");
                phase++;
            }
            if(phase==3&&m.level.dimension()==Level.OVERWORLD){
                RunTest.done(m,"PASS roundtrip returned to overworld "+p.blockPosition().toShortString());return;
            }
            RunTest.exercise.tick(m);
        }else{
            if(!p.isAlive()||!Pilot.active()){
                RunTest.done(m,"FAILED nether "+p.getHealth()+" "+Pilot.status);return;
            }
            if(Workshop.count(m,"blaze_rod")>=1){
                RunTest.done(m,"PASS nether genuine blaze rod from a generated fortress "+RunTest.bag(m));return;
            }
        }
        String msg=round?RunTest.exercise.status():Pilot.status;
        if(RunTest.ticks%120==0||!last.equals(msg)&&RunTest.ticks%10==0){
            last=msg;
            RunTest.log("NETHER "+p.blockPosition().toShortString()+" hp="+p.getHealth()+" arrows="+Workshop.count(m,"arrow")
                +" visibleBlazes="+m.level.getEntitiesOfClass(Blaze.class,p.getBoundingBox().inflate(48),p::hasLineOfSight).size()+" "+msg);
        }
    }
}
