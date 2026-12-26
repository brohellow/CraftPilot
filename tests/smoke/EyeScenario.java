package cn.craftpilot;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.projectile.EyeOfEnder;
import net.minecraft.world.item.*;
import net.minecraft.world.level.*;
import net.minecraft.world.phys.Vec3;

/** Actual generated terrain, one expendable eye, no world edits or structure location APIs. */
final class EyeScenario {
    private static GateRoute route;
    private static Vec3 origin,bearing;
    private static boolean consumed;
    static void advance(Minecraft m){
        if(!Boolean.getBoolean("pilot.sandbox")||!"eye".equals(System.getProperty("pilot.run"))
            ||!m.gameDirectory.getAbsolutePath().contains("pilot-sandbox-")||!Sense.solo(m))
            throw new IllegalStateException("EyeScenario requires an isolated smoke world");
        if(m.gui.screen()!=null||m.gui.overlay()!=null)return;
        var p=m.player;
        if(origin==null){
            if(!p.onGround())return;
            if(m.gameMode.getPlayerMode()!=GameType.SURVIVAL||m.level.dimension()!=Level.OVERWORLD
                ||!p.getInventory().isEmpty())throw new IllegalStateException("expected empty overworld survival fixture");
            var server=m.getSingleplayerServer();
            origin=p.position();
            server.execute(()->server.getPlayerList().getPlayers().getFirst().getInventory().add(new ItemStack(Items.ENDER_EYE,13)));
            RunTest.log("eye test start "+origin);return;
        }
        int count=Workshop.count(m,"ender_eye");
        if(route==null){
            if(count!=13)return;
            route=new GateRoute("stronghold");RunTest.exercise=route;
        }
        if(count==12)consumed=true;
        if(count<12)throw new IllegalStateException("eyes reserved for the portal were thrown");
        if(bearing==null)for(var eye:m.level.getEntitiesOfClass(EyeOfEnder.class,p.getBoundingBox().inflate(24))){
            var d=eye.position().subtract(origin);
            if(d.horizontalDistance()<4)continue;
            bearing=new Vec3(d.x,0,d.z).normalize();RunTest.log("eye projectile direction "+bearing);break;
        }
        if(RunTest.ticks%50==0)RunTest.log("eye position "+p.position()+" count="+count+" "+route.status());
        if(bearing!=null&&consumed&&p.position().subtract(origin).dot(bearing)>=10){
            RunTest.done(m,"PASS eye observed, travelled 10 blocks toward actual projectile "+route.status());return;
        }
        route.tick(m);
    }
}
