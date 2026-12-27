package cn.craftpilot;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.world.level.*;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.Difficulty;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.*;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
public class Smoke {
    static int step,tick,wait;
    static Vec3 initial;static BlockPos base;
    static String message="";
    public static void run(Minecraft m){
        if(!Boolean.getBoolean("pilot.sandbox") || !m.gameDirectory.getAbsolutePath().contains("pilot-sandbox-"))return;
        if(System.getProperty("pilot.run")!=null && step>0){RunTest.advance(m);return;}
        if(Boolean.getBoolean("pilot.reopen") && step>0){
            if(++tick>1500){m.stop();return;}
            if(m.player!=null&&m.gui.screen()==null&&m.gui.overlay()==null&&m.level!=null){
                if(step==1){
                    Site site=Site.load(m);
                    if(Boolean.getBoolean("pilot.galleryCheck")){
                        var other=Site.previous(m,site);
                        if(site!=null && site!=other && site.complete && other.complete){
                            var server=m.getSingleplayerServer();
                            int total=server.submit(()->{
                                int n=0;
                                for(var b:java.util.List.of(site,other))for(var piece:b.pieces)
                                    if(server.overworld().getBlockState(piece.pos()).is(piece.block()))n++;
                                return n;
                            }).join();
                            if(total==site.pieces.size()+other.pieces.size())System.out.println("DEMO VERIFIED "+total);
                        }
                        m.stop();return;
                    }
                    if(site==null || !site.complete || site.checked!=site.pieces.size() || Journal.exact("装备木镐到第2格")==null){
                        System.out.println("REOPEN missing state");m.stop();return;
                    }
                    System.out.println("REOPEN persisted project="+site.checked);
                    Pilot.start(m,"装备木镐到第2格",false);step++;
                }else if(!Pilot.active()){
                    System.out.println("REOPEN status="+Pilot.status);
                    Journal.flush();m.stop();
                }
            }
            return;
        }
        if(Boolean.getBoolean("pilot.gallery") && step>0){Gallery.advance(m);return;}
        if(Boolean.getBoolean("pilot.progression") && step>0){Progression.run(m);return;}
        tick++;
        if(tick%100==0 || !message.equals(Pilot.status)){
            message=Pilot.status;
            System.out.println("SMOKE tick="+tick+" step="+step+" focus="+m.isWindowActive()+" screen="+(m.gui.screen()==null?"game":m.gui.screen().getClass().getSimpleName())+" status="+message);
        }
        if(tick>2400){System.out.println("SMOKE TIMEOUT");m.stop();return;}
        if(step==0 && m.gui.screen() instanceof TitleScreen && m.gui.overlay()==null){
            step++;
            if(Boolean.getBoolean("pilot.reopen")){
                m.createWorldOpenFlows().openWorld(Boolean.getBoolean("pilot.galleryCheck")?"CraftPilot-Gallery":"PilotTest",m::stop);return;
            }
            if(System.getProperty("pilot.run")!=null){
                String mode=System.getProperty("pilot.run");
                if(mode.equals("resume")){m.createWorldOpenFlows().openWorld("PilotTest",m::stop);return;}
                boolean naturalLab=mode.equals("lab-axe")&&Boolean.getBoolean("pilot.trainingProbe")&&Boolean.getBoolean("pilot.emptyStart")&&Boolean.getBoolean("pilot.stoneStart")&&System.getProperty("pilot.naturalSeed")!=null;
                long seed=naturalLab?Long.parseLong(System.getProperty("pilot.naturalSeed")):24128L;
                boolean wild=naturalLab||mode.equals("natural")||mode.equals("advisor")||mode.equals("wild")||mode.equals("end")||mode.equals("eye")||mode.equals("return");
                var runSettings=new LevelSettings("Survival test",GameType.SURVIVAL,
                    new LevelSettings.DifficultySettings(wild||mode.startsWith("lab-")||mode.equals("lighting")||mode.equals("recovery")?Difficulty.NORMAL:Difficulty.PEACEFUL,false,false),false,WorldDataConfiguration.DEFAULT);
                m.createWorldOpenFlows().createFreshLevel("PilotTest",runSettings,new WorldOptions(seed,wild,false),
                    wild?WorldPresets::createNormalWorldDimensions:access->access.lookupOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).value().createWorldDimensions(),m.gui.screen());
                return;
            }
            var s=new LevelSettings("Pilot Test",GameType.CREATIVE,new LevelSettings.DifficultySettings(Difficulty.PEACEFUL,false,false),true,WorldDataConfiguration.DEFAULT);
            m.createWorldOpenFlows().createFreshLevel("PilotTest",s,new WorldOptions(24128L,false,false),
               access->access.lookupOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).value().createWorldDimensions(),m.gui.screen());
            return;
        }
        if(m.player==null || m.level==null || step==0)return;
        var p=m.player;
        if(wait>0){wait--;return;}
        if(step==2 && m.gui.screen() instanceof Panel){m.gui.setScreen(null);step++;wait=6;return;}
        if(m.gui.screen()!=null || m.gui.overlay()!=null || !p.onGround() || Pilot.active())return;
        switch(step){
            case 1 -> {m.gui.setScreen(new Panel());step++;wait=6;}
            case 3 -> {initial=p.position();Pilot.start(m,"请在平地向前走 10 ticks，只走一次，完成后结束任务。",true);step++;wait=18;}
            case 4 -> {
                System.out.println("SMOKE moved="+initial.distanceTo(p.position()));
                var stack=new ItemStack(Items.OAK_PLANKS,64);
                p.getInventory().setSelectedSlot(0);p.getInventory().setItem(0,stack);
                m.gameMode.handleCreativeModeItemAdd(stack,36);step++;wait=12;
            }
            case 5 -> {base=p.blockPosition();System.out.println("SMOKE start="+p.position());Pilot.start(m,"用手持的橡木板在这里建一间 5×5 小屋。",true);step++;wait=10;}
            case 6 -> {step++;wait=25;}
            case 7 -> {
                int count=0;for(var a:Action.hut()){
                    BlockPos q=base.offset(a.a(),a.b(),a.c());
                    if(m.level.getBlockState(q).is(Blocks.OAK_PLANKS))count++;
                    else if(count>0){System.out.println("SMOKE firstMissing="+a);break;}
                }
                System.out.println("SMOKE count="+count+" status="+Pilot.status);step++;
                var server=m.getSingleplayerServer();
                server.execute(()->{
                    server.overworld().setBlockAndUpdate(base.east(),Blocks.OAK_LOG.defaultBlockState());
                    server.getPlayerList().getPlayers().getFirst().setGameMode(GameType.SURVIVAL);
                });
                wait=25;
            }
            case 8 -> {
                System.out.println("SMOKE survival="+!p.isCreative()+" before="+Pilot.block(m,base.east()));
                Pilot.start(m,"请只采集一次，挖掉东边紧挨着我的这块橡木原木，使用 mine，坐标 x=1 y=0 z=0。",true);
                step++;wait=10;
            }
            case 9 -> {
                System.out.println("SMOKE after="+Pilot.block(m,base.east())+" status="+Pilot.status);
                step++;var server=m.getSingleplayerServer();server.execute(()->server.overworld().setBlockAndUpdate(base.west(),Blocks.OAK_LOG.defaultBlockState()));wait=20;
            }
            case 10 -> {
                Pilot.start(m,Pilot.EXPLORE,true);step++;wait=12;
            }
            case 11 -> {
                System.out.println("SMOKE exploration="+Pilot.block(m,base.west())+" status="+Pilot.status);
                step++;m.stop();
            }
        }
    }
}
