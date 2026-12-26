package cn.craftpilot;

import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.item.*;
import net.minecraft.core.BlockPos;

/** Isolated return-path fixture. Scripted boss damage is deliberately NOT a combat test. */
final class ReturnScenario {
    static Journey state;
    static int phase,wait;
    static volatile boolean fixtureHit;
    static void advance(Minecraft m){
        if(!Boolean.getBoolean("pilot.sandbox")||!"return".equals(System.getProperty("pilot.run"))||!Sense.solo(m))
            throw new IllegalStateException("fixture guard");
        var p=m.player;
        var server=m.getSingleplayerServer();var uuid=p.getUUID();
        if(phase==0){
            if(!p.onGround()||m.gui.screen()!=null||m.gui.overlay()!=null)return;
            Pilot.survive(m);state=Pilot.run.j;phase++;return;
        }
        if(!Pilot.active()){
            RunTest.done(m,(state.finished&&state.dragon&&state.credits&&state.deaths==0&&fixtureHit&&m.level.dimension()==Level.OVERWORLD?
                "PASS return":"FAILED return")+" SCRIPTED DAMAGE (return path only) "+Pilot.status+" "+state.last);return;
        }
        if(phase==1&&state.baseline){
            RunTest.log("RETURN FIXTURE moves player to End and supplies scripted boss damage for exit testing only");
            server.execute(()->{
                var user=server.getPlayerList().getPlayer(uuid);var level=server.getLevel(Level.END);
                level.getChunk(0,0);
                var surface=level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING,new BlockPos(10,60,0));
                user.getInventory().add(new ItemStack(Items.IRON_SWORD));
                user.teleportTo(level,surface.getX()+.5,Math.max(61,surface.getY()),surface.getZ()+.5,Set.of(),90f,30f,true);
            });
            phase++;return;
        }
        if(phase==2&&m.level.dimension()==Level.END&&state.phase.equals("末地决战")&&!fixtureHit&&++wait%20==0){
            server.execute(()->{
                if(fixtureHit)return;
                var user=server.getPlayerList().getPlayer(uuid);var level=server.getLevel(Level.END);
                for(var e:level.getAllEntities())if(e instanceof EnderDragon dragon){
                    fixtureHit=dragon.hurt(level,dragon.head,level.damageSources().playerAttack(user),1000f);
                    break;
                }
            });
        }
        if(RunTest.ticks%40==0)RunTest.log("RETURN ONLY pos="+p.blockPosition().toShortString()+" damageFixture="+fixtureHit+
            " progress="+state.dragon+" portal="+state.exitStarted+" credits="+state.credits+" "+Pilot.status);
    }
}
