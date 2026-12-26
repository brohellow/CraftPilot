package cn.craftpilot;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.*;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import static cn.craftpilot.RunTest.*;

final class LightScenario {
    static BlockPos camp,dark;
    static boolean charcoal,furnace,seenDark;
    static int before;
    static void check(boolean ok,String why){if(!ok)throw new IllegalStateException(why+" / "+Pilot.status+" "+bag(Minecraft.getInstance()));}
    static void advance(Minecraft m){
        if(wait-->0)return;
        var p=m.player;var server=m.getSingleplayerServer();
        if(ticks%100==0)log("light="+MineLight.light(m)+" "+Pilot.status+" "+bag(m));
        if(stage==0){
            if(m.gui.screen()!=null||m.gui.overlay()!=null||!p.onGround())return;
            camp=p.blockPosition().immutable();dark=camp.east(24);
            server.execute(()->{
                var world=server.overworld();var u=server.getPlayerList().getPlayers().getFirst();
                for(int x=-17;x<=17;x++)for(int z=-17;z<=17;z++)
                    world.setBlockAndUpdate(dark.offset(x,3,z),Blocks.STONE.defaultBlockState());
                for(int i=0;i<5;i++)world.setBlockAndUpdate(dark.east(3+i),Blocks.IRON_ORE.defaultBlockState());
                for(var stack:new ItemStack[]{new ItemStack(Items.STONE_PICKAXE),new ItemStack(Items.STONE_PICKAXE),
                    new ItemStack(Items.STONE_SWORD),new ItemStack(Items.OAK_LOG,10),new ItemStack(Items.COBBLESTONE,8)})
                    u.getInventory().add(stack);
            });
            stage++;wait=30;return;
        }
        if(stage==1){
            check(Workshop.count(m,"fuel")==0&&Workshop.count(m,"torch")==0,"fixture");
            Pilot.survive(m);stage++;return;
        }
        if(stage==2){
            check(Pilot.run!=null,"challenge stopped");
            furnace|=Smelter.nearby(m)||Workshop.count(m,"furnace")>0;
            charcoal|=Workshop.count(m,"charcoal")>=1;
            if(Workshop.count(m,"torch")<12||m.gui.screen()!=null)return;
            check(furnace&&charcoal,"no charcoal chain");
            before=Workshop.count(m,"torch");log("charcoal + torches "+bag(m));
            Pilot.stop(m,"暗区测试");Journal.flush();
            server.execute(()->server.getPlayerList().getPlayers().getFirst().teleportTo(server.overworld(),
                dark.getX()+.5,dark.getY(),dark.getZ()+.5,java.util.Set.of(),0f,0f,true));
            stage++;wait=30;return;
        }
        if(stage==3){
            check(p.blockPosition().equals(dark)&&MineLight.dark(m),"expected dark mine");
            seenDark=true;log("dark before "+MineLight.light(m));Pilot.survive(m);stage++;return;
        }
        check(Pilot.run!=null,"stopped in mine");
        if(stage==4 && Pilot.run.j.torchesPlaced>0){
            check(seenDark&&MineLight.light(m)>=10&&Workshop.count(m,"torch")==before-1,"light not confirmed");
            boolean lit=server.submit(()->{
                var l=server.overworld();
                for(var q:BlockPos.withinManhattan(dark,2,1,2))if(l.getBlockState(q).is(Blocks.TORCH)
                    && l.getBrightness(LightLayer.BLOCK,q)>=12)return true;
                return false;
            }).join();
            check(lit,"server torch missing");
            log("server verified torch, brightness="+MineLight.light(m));stage++;return;
        }
        if(stage==5 && Workshop.count(m,"raw_iron")>0){
            check(Workshop.count(m,"torch")==before-1,"placed duplicate torches");
            done(m,"PASS lighting charcoal, torch, light and resumed mining "+bag(m));
        }
    }
}
