package cn.craftpilot;
import net.minecraft.client.*;
import net.minecraft.core.*;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.item.Items;
import java.util.*;
import java.nio.file.*;

public final class Progression {
    static int stage,ticks,delay; static boolean resumed;
    static BlockPos home;
    static String msg="";
    static void log(String s){System.out.println("PLAYTEST "+s);}
    static void step(int wait){stage++;delay=wait;}
    static void check(boolean yes,String reason){if(!yes)throw new IllegalStateException(reason+" / "+Pilot.status);}
    static void run(Minecraft m){
        try{advance(m);}catch(Exception e){log("FAILED step="+stage+" reason="+e);e.printStackTrace();m.stop();}
    }
    static void advance(Minecraft m)throws Exception{
        if(++ticks>5000)throw new IllegalStateException("Timeout");
        if(!msg.equals(Pilot.status)){msg=Pilot.status;log("step="+stage+" "+msg);}
        if(delay-->0)return;
        var p=m.player;var s=m.getSingleplayerServer();
        if(stage==2 && Pilot.active() && !resumed && p.blockPosition().distSqr(home)>3){
            Pilot.stop(m,"中断导航测试");Journal.flush();resumed=true;Pilot.resume(m);log("resumed navigation");return;
        }
        if(stage==9 && Pilot.active() && Site.latest.checked>=128){
            Pilot.stop(m,"测试中断");Journal.flush();log("paused="+Site.latest.checked);Site.latest=null;step(10);return;
        }
        if(Pilot.active()||m.gui.screen()!=null||m.gui.overlay()!=null||s==null||p==null)return;
        if(stage<11 && !p.onGround())return;
        switch(stage){
            case 0 -> {
                home=p.blockPosition();
                s.execute(()->{
                    var l=s.overworld();var user=s.getPlayerList().getPlayers().getFirst();
                    user.setGameMode(GameType.SURVIVAL);
                    for(int i=0;i<2;i++)l.setBlockAndUpdate(home.east(3).above(i),Blocks.STONE.defaultBlockState());
                    l.setBlockAndUpdate(home.east(7),Blocks.STONE.defaultBlockState());
                    for(int i=0;i<4;i++)l.setBlockAndUpdate(home.east(13).above(i),Blocks.OAK_LOG.defaultBlockState());
                    for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)l.setBlockAndUpdate(home.east(13).offset(x,4,z),Blocks.OAK_LEAVES.defaultBlockState());
                });step(20);
            }
            case 1 -> {Pilot.start(m,"寻路6,0,0",false);step(8);}
            case 2 -> {check(p.blockPosition().equals(home.east(6)),"detour");log("detour OK");Pilot.start(m,"寻路1,1,0",false);step(8);}
            case 3 -> {check(p.blockPosition().equals(home.east(7).above()),"climb");log("climb OK");Pilot.start(m,"寻路1,-1,0",false);step(8);}
            case 4 -> {
                check(p.blockPosition().equals(home.east(8)),"descend");log("descend OK");
                Pilot.mission(m,"从零开始，先采集3块原木，然后制作一把木镐，最后把木镐装备到快捷栏第2格。",true,false);step(15);
            }
            case 5 -> {
                log("inventory logs="+Workshop.count(m,"log")+" boards="+Workshop.count(m,"planks")+" picks="+Workshop.count(m,"wooden_pickaxe"));
                check(p.getMainHandItem().is(Items.WOODEN_PICKAXE)&&p.getInventory().getSelectedSlot()==1,"pickaxe equip");
                log("survival crafting OK");Pilot.start(m,"装备木镐到第2格",false);step(8);
            }
            case 6 -> {
                Pilot.start(m,"装备木镐到第2格",false);step(8);
            }
            case 7 -> {
                check(Pilot.status.contains("复用成功"),"memory");
                log("memory OK");
                s.execute(()->s.getPlayerList().getPlayers().getFirst().setGameMode(GameType.CREATIVE));step(15);
            }
            case 8 -> {
                p.setYRot(180);p.setXRot(0);
                String raw=Files.readString(m.gameDirectory.toPath().resolve("palace.json"));
                Site.preview(m,"中式皇宫",raw,Design.parse(raw));Pilot.construct(m,Site.latest);step(2);
            }
            case 9 -> throw new IllegalStateException("construction stopped: "+Pilot.status);
            case 10 -> {
                Site.load(m);check(Site.latest.checked>0,"persist");Pilot.construct(m,Site.latest);step(2);
            }
            case 11 -> {
                check(Site.latest.complete,"finished");log("verified="+Site.latest.checked+" size="+Site.latest.dimensions());
                var origin=Site.latest.origin;
                s.execute(()->{
                    var u=s.getPlayerList().getPlayers().getFirst();
                    u.getAbilities().flying=true;u.onUpdateAbilities();
                    u.teleportTo(s.overworld(),origin.getX()+15,origin.getY()+21,origin.getZ()+19,Set.of(),156f,26f,true);
                });step(60);
            }
            case 12 -> {if(!m.gui.hud.isHidden())m.gui.hud.toggle();p.setYRot(156f);p.setXRot(26f);step(16);}
            case 13 -> {Screenshot.grab(m,false);step(45);}
            case 14 -> {log("DONE");Journal.flush();m.stop();}
        }
    }
}



