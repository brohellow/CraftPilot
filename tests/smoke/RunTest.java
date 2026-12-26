package cn.craftpilot;

import net.minecraft.client.Minecraft;
import net.minecraft.world.level.GameType;
import net.minecraft.world.item.*;
import java.nio.file.*;
import java.util.*;

final class RunTest {
    static int ticks,stage,wait;
    static String last="";
    static RunStep exercise;
    static final String mode=System.getProperty("pilot.run");
    static void log(String msg){System.out.println("RUNTEST "+ticks+" "+msg);}
    static void done(Minecraft m,String reason){
        if(Pilot.active())Pilot.stop(m,"测试停止");
        if(exercise!=null)exercise.cancel(m);
        Journal.flush();log(reason);m.stop();
    }
    static String bag(Minecraft m){
        Map<String,Integer> inv=new TreeMap<>();
        for(int i=0;i<36;i++){
            var stack=m.player.getInventory().getItem(i);
            if(!stack.isEmpty())inv.merge(SurvivalHands.item(stack),stack.getCount(),Integer::sum);
        }
        return inv.toString();
    }
    static void advance(Minecraft m){
        try{
            if(mode.startsWith("lab-")){ModelLab.advance(m,mode);return;}
            ticks++;
            if(ticks>Integer.getInteger("pilot.limit",7200) || Files.exists(m.gameDirectory.toPath().resolve("STOP"))){
                done(m,"BUDGET "+Pilot.status);return;
            }
            if(m.player==null||m.level==null||m.gameMode==null||m.getSingleplayerServer()==null)return;
            if(mode.equals("smart")||mode.equals("local")){SmartScenario.advance(m);return;}
            if(mode.equals("lighting")){LightScenario.advance(m);return;}
            if(mode.equals("pool")){PoolScenario.advance(m);return;}
            if(mode.equals("water")){WaterScenario.advance(m);return;}
            if(mode.equals("eye")){EyeScenario.advance(m);return;}
            if(mode.equals("return")){ReturnScenario.advance(m);return;}
            if(mode.equals("frames")){FrameScenario.advance(m);return;}
            if(mode.equals("end")){EndScenario.advance(m);return;}
            var p=m.player;
            if(ticks%200==0||!last.equals(Pilot.status)&&ticks%10==0){
                last=Pilot.status;
                log(m.level.dimension().identifier()+" "+p.blockPosition().toShortString()+" hp="+p.getHealth()+" food="+p.getFoodData().getFoodLevel()+" "+last+" "+bag(m));
            }
            if(wait-->0)return;
            if(mode.equals("natural")){
                if(stage==0){
                    if(m.gui.screen()!=null||m.gui.overlay()!=null||!p.onGround())return;
                    if(!p.getInventory().isEmpty())throw new IllegalStateException("expected empty bag");
                    log("BEGIN natural empty bag");
                    stage++;wait=50;return;
                }
                if(stage==1){
                    Pilot.start(m,"帮我从零弄一把石镐，做好后放在快捷栏第3格并选中它。",true);
                    stage++;return;
                }
                if(Pilot.active())return;
                if(!p.getMainHandItem().is(Items.STONE_PICKAXE)||p.getInventory().getSelectedSlot()!=2)
                    throw new IllegalStateException(Pilot.status+" / "+bag(m));
                done(m,"PASS natural "+Pilot.status+" "+bag(m));return;
            }
            if(stage==0){
                if(m.gui.screen()!=null||m.gui.overlay()!=null||!p.onGround())return;
                if(m.gameMode.getPlayerMode()!=GameType.SURVIVAL)throw new IllegalStateException("wrong game type");
                log("spawn "+Pilot.block(m,p.blockPosition().below())+" / "+Pilot.block(m,p.blockPosition())+" / "+Pilot.block(m,p.blockPosition().above()));
                log("BEGIN mode="+mode+" empty="+p.getInventory().isEmpty()+" difficulty="+m.level.getDifficulty()+" "+p.blockPosition().toShortString());
                if(mode.equals("recovery")){
                    Pilot.survive(m);stage++;return;
                }
                if(mode.equals("wild")||mode.equals("resume")||mode.equals("advisor")){
                    if(mode.equals("wild")&&!p.getInventory().isEmpty())throw new IllegalStateException("inventory not empty");
                    Pilot.survive(m,mode.equals("advisor")||mode.equals("resume"));stage++;return;
                }
                var s=m.getSingleplayerServer();
                s.execute(()->{
                    var user=s.getPlayerList().getPlayers().getFirst();
                    if(mode.equals("workshop")){
                        Item[] items={Items.OAK_LOG,Items.COBBLESTONE,Items.STRING,Items.FLINT,Items.FEATHER,Items.IRON_INGOT,Items.RAW_IRON,Items.COAL,Items.ENDER_PEARL,Items.BLAZE_ROD};
                        for(var item:items)user.getInventory().add(new ItemStack(item,Math.min(item.getDefaultMaxStackSize(),32)));
                    }
                    if(mode.equals("portal")){
                        for(var item:List.of(Items.OBSIDIAN,Items.COBBLESTONE,Items.FLINT_AND_STEEL,Items.DIAMOND_PICKAXE))
                            user.getInventory().add(new ItemStack(item,Math.min(item.getDefaultMaxStackSize(),32)));
                    }
                });
                stage++;wait=20;return;
            }
            if(mode.equals("wild")||mode.equals("resume")||mode.equals("advisor")){
                if(!Pilot.active()){done(m,"STOPPED "+Pilot.status);return;}
                if(mode.equals("advisor")&&Pilot.run.j.aiDecisions>0&&Pilot.run.j.phase.indexOf("研判")<0){
                    var j=Pilot.run.j;
                    var record=j.events.stream().map(Journey.Event::detail).filter(s->s.contains("本地模型")).findFirst().orElseThrow();
                    done(m,"PASS advisor "+record+" next="+j.phase+" "+bag(m));return;
                }
                if(mode.equals("wild") && stage==1 && ticks>400 && Workshop.count(m,"wooden_pickaxe")>0 && m.gui.screen()==null && p.onGround()){
                    Pilot.stop(m,"测试暂停");Journal.flush();var j=Journey.load(m);
                    if(j.ticks==0 || !j.baseline)throw new IllegalStateException("empty checkpoint");
                    log("CHECKPOINT "+j.phase+" ticks="+j.ticks);
                    Pilot.survive(m);stage++;
                }
                return;
            }
            if(mode.equals("recovery")){
                if(Pilot.run==null)throw new IllegalStateException("stopped before recovery "+Pilot.status);
                var j=Pilot.run.j;
                if(stage==1 && j.baseline){
                    var server=m.getSingleplayerServer();
                    server.execute(()->{
                        var user=server.getPlayerList().getPlayers().getFirst();
                        user.getInventory().add(new ItemStack(Items.IRON_SWORD));
                        user.kill(server.overworld());
                    });
                    log("test-only death after baseline");stage++;return;
                }
                if(stage==2 && j.deaths>0 && p.isAlive() && j.death==null){
                    if(j.dragon||j.finished||j.deaths!=1||Workshop.count(m,"iron_sword")!=1)
                        throw new IllegalStateException("incorrect recovery evidence "+bag(m));
                    done(m,"PASS recovery "+bag(m));return;
                }
                return;
            }
            if(mode.equals("workshop")){
                String[] recipes={"furnace","bow","arrow","iron_helmet","iron_chestplate","iron_leggings","iron_boots","flint_and_steel","ender_eye","bucket","shield"};
                if(exercise==null){
                    if(stage<=recipes.length)exercise=new Workshop(recipes[stage-1],1);
                    else if(stage==recipes.length+1)exercise=new Smelter("raw_iron","iron_ingot",Workshop.count(m,"iron_ingot")+2);
                    else {done(m,"PASS workshop "+bag(m));return;}
                }
                if(exercise.tick(m)){log("OK "+stage+" "+exercise.status());exercise=null;stage++;wait=5;}
                return;
            }
            if(mode.equals("portal")){
                if(m.level.dimension()==net.minecraft.world.level.Level.NETHER){done(m,"PASS portal");return;}
                if(m.gui.screen()!=null)return;
                if(exercise==null)exercise=new GateRoute("nether");
                exercise.tick(m);
                if(ticks%40==0)log(exercise.status());
            }
        }catch(Exception ex){ex.printStackTrace();done(m,"FAILED "+ex);}
    }
}
