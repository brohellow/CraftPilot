package cn.craftpilot;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.boss.enderdragon.*;
import net.minecraft.world.item.*;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.*;

/** Isolated final-stage fixture only. No test classes are shipped in the production mod. */
final class EndScenario {
    private static int phase,lastArrows=96,lastFailures;
    private static float hp=20;
    private static Journey journey;
    private static CompletableFuture<Boolean> setup;
    private static CompletableFuture<String> report;
    private static String lastStatus="";
    // These values and all server entities below are accessed exclusively on the integrated server thread.
    private static final Map<UUID,EndCrystal> known=new HashMap<>();
    private static final Set<UUID> destroyed=new HashSet<>();
    private static float lastDragon=-1,lastPlayer=20;
    private static int hits;
    private static String sample(ServerLevel world,UUID player,boolean periodic){
        StringBuilder out=new StringBuilder();
        int live=0;EnderDragon dragon=null;
        for(var e:world.getAllEntities()){
            if(e instanceof EndCrystal c && c.isAlive()){known.put(c.getUUID(),c);live++;}
            if(e instanceof EnderDragon d)dragon=d;
        }
        for(var c:known.values()){
            if(c.getRemovalReason()==Entity.RemovalReason.KILLED && destroyed.add(c.getUUID()))
                out.append(" CRYSTAL_KILLED@").append(c.blockPosition().toShortString());
        }
        var user=world.getServer().getPlayerList().getPlayer(player);
        if(user!=null){
            if(user.getHealth()<lastPlayer){
                var damage=user.getLastDamageSource();
                out.append(" PLAYER_DAMAGE=").append(lastPlayer-user.getHealth()).append(" cause=")
                    .append(damage==null?"unspecified":damage.getMsgId());
            }
            lastPlayer=user.getHealth();
        }
        if(dragon!=null){
            float health=dragon.getHealth();
            if(lastDragon>=0 && health<lastDragon){
                var src=dragon.getLastDamageSource();
                boolean byPlayer=src!=null && src.getEntity()!=null && player.equals(src.getEntity().getUUID());
                if(byPlayer)hits++;
                out.append(" DRAGON_DAMAGE=").append(lastDragon-health).append(" source=")
                    .append(src==null?"unspecified":src.getMsgId()).append(" player=").append(byPlayer);
            }
            if(lastDragon<0 || periodic || out.length()>0)
                out.append(" dragonHp=").append(health).append(" phase=").append(dragon.getPhaseManager().getCurrentPhase().getPhase());
            lastDragon=health;
        }
        if(periodic || out.length()>0)out.append(" loadedCrystals=").append(live).append(" killedCrystals=")
            .append(destroyed.size()).append(" playerDamageEvents=").append(hits);
        return out.toString();
    }
    static void advance(Minecraft m){
        if(!Boolean.getBoolean("pilot.sandbox") || !"end".equals(System.getProperty("pilot.run"))
            || !m.gameDirectory.getAbsolutePath().contains("pilot-sandbox-") || !Sense.solo(m))
            throw new IllegalStateException("EndScenario requires the isolated smoke launcher");
        var server=m.getSingleplayerServer();
        var p=m.player;
        if(phase==0){
            if(m.gui.screen()!=null || m.gui.overlay()!=null || !p.onGround())return;
            if(m.level.dimension()!=Level.OVERWORLD || !p.getInventory().isEmpty())
                throw new IllegalStateException("EndScenario requires a new empty overworld fixture");
            Pilot.survive(m);
            if(Pilot.run==null)throw new IllegalStateException("could not start: "+Pilot.status);
            journey=Pilot.run.j;phase=1;RunTest.log("END_FIXTURE start in overworld, waiting for advancement baseline");
            return;
        }
        if(!Pilot.active()){
            RunTest.done(m,(journey.finished?"PASS end":"FAILED end")+" dragon="+journey.dragon+
                " exit="+journey.exitStarted+" deaths="+journey.deaths+" screen="+
                (m.gui.screen()==null?"none":m.gui.screen().getClass().getSimpleName())+" "+Pilot.status);
            return;
        }
        var uuid=p.getUUID();
        if(phase==1){
            if(!journey.baseline)return;
            if(journey.dragon || m.level.dimension()!=Level.OVERWORLD)
                throw new IllegalStateException("bad baseline");
            RunTest.log("END_FIXTURE baseline clean, supplying iron kit, 96 arrows, 96 blocks and vanilla End arrival");
            setup=server.submit(()->{
                var user=server.getPlayerList().getPlayer(uuid);
                if(user==null || user.level()!=server.overworld() || server.isPublished())return false;
                user.setItemSlot(EquipmentSlot.HEAD,new ItemStack(Items.IRON_HELMET));
                user.setItemSlot(EquipmentSlot.CHEST,new ItemStack(Items.IRON_CHESTPLATE));
                user.setItemSlot(EquipmentSlot.LEGS,new ItemStack(Items.IRON_LEGGINGS));
                user.setItemSlot(EquipmentSlot.FEET,new ItemStack(Items.IRON_BOOTS));
                for(var item:List.of(Items.IRON_SWORD,Items.BOW,Items.DIAMOND_PICKAXE,Items.WATER_BUCKET))user.getInventory().add(new ItemStack(item));
                for(var item:List.of(Items.ARROW,Items.COBBLESTONE)){
                    user.getInventory().add(new ItemStack(item,64));user.getInventory().add(new ItemStack(item,32));
                }
                user.getInventory().add(new ItemStack(Items.COOKED_BEEF,24));
                var destination=((EndPortalBlock)Blocks.END_PORTAL).getPortalDestination(server.overworld(),user,user.blockPosition());
                return destination!=null && user.teleport(destination)!=null;
            });
            phase=2;return;
        }
        if(phase==2){
            if(!setup.isDone())return;
            if(!setup.join())throw new IllegalStateException("test portal transfer failed");
            if(m.level.dimension()!=Level.END || !p.onGround())return;
            RunTest.log("END_FIXTURE actual spawn "+p.blockPosition().toShortString()+" floor="+
                Pilot.block(m,p.blockPosition().below())+" kit="+RunTest.bag(m));
            phase=3;
        }
        if(m.level.dimension()!=Level.END)return;
        if(report!=null && report.isDone()){
            String line=report.join();report=null;if(!line.isEmpty())RunTest.log("END_EVIDENCE"+line);
        }
        if(report==null && RunTest.ticks%3==0){
            boolean periodic=RunTest.ticks%120==0;
            report=server.submit(()->sample(server.getLevel(Level.END),uuid,periodic));
        }
        int arrows=Workshop.count(m,"arrow");
        if(lastArrows!=arrows || p.getHealth()<hp || !lastStatus.equals(Pilot.status) || RunTest.ticks%120==0){
            RunTest.log("END_ACTION "+p.blockPosition().toShortString()+" hp="+p.getHealth()+" arrows="+arrows+
                " blocks="+Workshop.count(m,"cobblestone")+" held="+SurvivalHands.item(p.getMainHandItem())+
                " use="+p.getTicksUsingItem()+" "+Pilot.status);
            hp=p.getHealth();lastArrows=arrows;lastStatus=Pilot.status;
        }
        if(journey.failures!=lastFailures){
            lastFailures=journey.failures;
            RunTest.log("END_FAILURE #"+lastFailures+" at "+p.blockPosition().toShortString()+" "+journey.last);
        }
        if(!p.isAlive() || journey.deaths>0)
            RunTest.done(m,"FAILED end death at "+p.blockPosition().toShortString()+" "+Pilot.status);
    }
}
