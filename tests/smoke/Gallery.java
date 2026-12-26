package cn.craftpilot;

import net.minecraft.client.*;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import java.util.Set;

final class Gallery {
    static int step,delay,ticks,test;
    static String last="";
    static BlockPos origin;
    static void advance(Minecraft m){
        try{run(m);}catch(Exception e){e.printStackTrace();Progression.log("FAILED "+e);m.stop();}
    }
    static void next(int n){step++;delay=n;}
    static void run(Minecraft m){
        if(++ticks>9400)throw new IllegalStateException("Timeout");
        if(!last.equals(Pilot.status)){Progression.log("gallery "+step+" "+Pilot.status);last=Pilot.status;}
        if(delay-->0 || Pilot.active() || m.player==null||m.level==null||m.gui.overlay()!=null)return;
        var p=m.player;var server=m.getSingleplayerServer();
        if(step==0 && (m.gui.screen()!=null||!p.onGround()))return;
        if(step==2 && (!m.isWindowActive()||(m.gui.screen()!=null && !(m.gui.screen() instanceof Panel))||!p.onGround()))return;
        switch(step){
            case 0 -> {
                if(!m.gui.hud.isHidden())m.gui.hud.toggle();
                m.gui.setScreen(new Panel());next(12);
            }
            case 1 -> {Screenshot.grab(m,false);next(12);}
            case 2 -> {
                m.gui.setScreen(null);p.setXRot(0);p.setYRot(180);
                var goal=test==0?"给我造一座带中轴院落、红墙金顶的中式皇宫。":"在这里造一座白色圆顶天文馆，搭配蓝色穹顶、两边各一座观星塔和前面的镜池。";
                Pilot.mission(m,goal,true,true);p.setYRot(90);next(20);
            }
            case 3 -> {
                Progression.check(Site.latest!=null && !Site.latest.complete,"blueprint");
                var site=Site.latest;
                Progression.check(site.face==net.minecraft.core.Direction.NORTH,"anchor orientation");
                Progression.log("generated "+site.design.title()+" "+site.dimensions()+" "+site.pieces.size());
                m.gui.setScreen(new PlanView(site));next(14);
            }
            case 4 -> {Screenshot.grab(m,false);next(15);}
            case 5 -> {
                m.gui.setScreen(null);
                var q=Site.latest.pieces.getFirst().pos();
                server.execute(()->server.overworld().setBlockAndUpdate(q,Blocks.OBSIDIAN.defaultBlockState()));
                next(10);
            }
            case 6 -> {Pilot.construct(m,Site.latest);next(5);}
            case 7 -> {
                var q=Site.latest.pieces.getFirst().pos();
                Progression.check(!Site.latest.complete && Site.latest.checked==0 && m.level.getBlockState(q).is(Blocks.OBSIDIAN) && Pilot.status.contains("已有方块"),"no overwrite");
                Progression.log("obstacle preserved");
                server.execute(()->server.overworld().setBlockAndUpdate(q,Blocks.AIR.defaultBlockState()));
                next(10);
            }
            case 8 -> {Pilot.construct(m,Site.latest);next(5);}
            case 9 -> {
                var site=Site.latest;Progression.check(site.complete,"completed "+Pilot.status);
                Progression.log("verified="+site.checked+" size="+site.dimensions());
                origin=site.origin;
                server.execute(()->{
                    var u=server.getPlayerList().getPlayers().getFirst();
                    u.getAbilities().flying=true;u.onUpdateAbilities();
                    var eye=origin.relative(site.face.getOpposite(),test==0?20:21).relative(site.face.getClockWise(),test==0?12:7);
                    u.teleportTo(server.overworld(),eye.getX()+0.5,eye.getY()+(test==0?18:16),eye.getZ()+0.5,Set.of(),156f,24f,true);
                });next(75);
            }
            case 10 -> {if(!m.gui.hud.isHidden())m.gui.hud.toggle();var center=origin.relative(Site.latest.face,test==0?15:12).above(test==0?6:7);
                var look=net.minecraft.world.phys.Vec3.atCenterOf(center).subtract(p.getEyePosition());
                p.setYRot((float)Math.toDegrees(Math.atan2(-look.x,look.z)));
                p.setXRot((float)-Math.toDegrees(Math.atan2(look.y,Math.hypot(look.x,look.z))));next(20);}
            case 11 -> {Screenshot.grab(m,false);next(30);}
            case 12 -> {
                if(test==1){
                    var old=Site.previous(m,Site.latest);Progression.check(!old.design.title().contains("天文") && old.complete,"old project");
                    var newer=Site.previous(m,old);Progression.check(newer.complete && !newer.data.id().equals(old.data.id()),"new project");
                    Progression.log("project history OK");Progression.log("GALLERY DONE");Journal.flush();m.stop();return;}
                test=1;
                server.execute(()->{
                    var u=server.getPlayerList().getPlayers().getFirst();
                    u.teleportTo(server.overworld(),origin.getX()+70.5,origin.getY(),origin.getZ()+4.5,Set.of(),180,0,true);
                    u.getAbilities().flying=false;u.onUpdateAbilities();
                });step=2;delay=60;
            }
        }
    }
}

