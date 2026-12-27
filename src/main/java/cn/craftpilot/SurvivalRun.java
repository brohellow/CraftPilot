package cn.craftpilot;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.*;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.Blocks;
import static cn.craftpilot.Workshop.count;

/** Closed-loop survivor. Decide from the actual inventory and dimension after each operation. */
final class SurvivalRun {
    private final IntegratedServer server;
    private final UUID player;
    final Journey j;
    private final Brain advisor;
    private long coalRetry;
    private final String test;
    private String action="";
    private boolean reviewing;
    private final Map<String,Integer> blocked=new HashMap<>();
    private final Deque<String> planned=new ArrayDeque<>();
    private float actionHealth;
    private record Option(String description,Runnable run){}
    private RunStep step;
    private GateRoute suspended;
    private String resumePhase;
    private int cleanup;
    private CompletableFuture<Boolean> proof;
    private boolean fortress,respawning,winning,nearExit;
    private int delay,waiting,quiet,failed,leg,again;
    private String label="",lastFailure="";
    private final Deque<BlockPos> recent=new ArrayDeque<>();
    private int progressionRoams;
    private static boolean trialRoutes(Minecraft m){
        return RunRecorder.progression(m)&&Boolean.getBoolean("pilot.naturalRoutes");
    }
    private static boolean trialField(Minecraft m){
        return trialRoutes(m)&&Boolean.getBoolean("pilot.naturalField");
    }
    private long progressionCombatStart;
    private static final int EYES=20;
    private record Armor(EquipmentSlot slot,String id,int iron){}
    private static final List<Armor> SUIT=List.of(new Armor(EquipmentSlot.CHEST,"iron_chestplate",8),
        new Armor(EquipmentSlot.LEGS,"iron_leggings",7),new Armor(EquipmentSlot.HEAD,"iron_helmet",5),
        new Armor(EquipmentSlot.FEET,"iron_boots",4));

    static boolean matches(String goal){
        return goal!=null&&!goal.matches("(?is).*(不|别|停止|暂停|禁止|don't|do not|cancel).*")
            && goal.matches("(?is).*(通关|击败末影龙|打败末影龙|打末影龙|击杀末影龙|屠龙|beat (the game|minecraft)|kill the ender dragon).*");
    }
    static void check(Minecraft m){
        if(!Sense.solo(m)||m.player==null||m.level==null||m.gameMode==null)
            throw new IllegalStateException("仅支持未开放局域网的单人存档");
        if(m.gameMode.getPlayerMode()!=GameType.SURVIVAL||m.getSingleplayerServer().isHardcore())
            throw new IllegalStateException("请使用非极限的生存模式");
        if(m.level.getDifficulty()==Difficulty.PEACEFUL)throw new IllegalStateException("和平难度缺少必要敌对生物");
    }
    SurvivalRun(Minecraft m,boolean advise,String test){
        if(advise&&!RunAdvisor.available(Pilot.brain))throw new IllegalStateException("请先配置模型和密钥");
        this.test=test.strip();
        advisor=advise?Pilot.brain:null;
        check(m);server=m.getSingleplayerServer();player=m.player.getUUID();
        Atlas.load(m);j=Journey.load(m);
        if(j.finished)throw new IllegalStateException("这个存档已验证击龙并返回");
        j.recorder=new RunRecorder(m,j,advisor,this.test);
        proof=advancement();
        j.event(m,j.ticks>0?"从当前装备恢复挑战":"检查世界、角色与原版击龙进度");
    }
    private CompletableFuture<Boolean> advancement(){
        return server.submit(()->{
            var p=server.getPlayerList().getPlayer(player);
            var a=server.getAdvancements().get(Identifier.parse("minecraft:end/kill_dragon"));
            if(p==null||a==null)throw new IllegalStateException("无法核实击龙进度");
            return p.getAdvancements().getOrStartProgress(a).isDone();
        });
    }
    private void verify(Minecraft m){
        if(proof==null && !j.dragon && m.level.dimension()==Level.END && j.ticks%20==0)proof=advancement();
        if(proof==null||!proof.isDone())return;
        if(proof.isCompletedExceptionally())throw new IllegalStateException("无法核实原版击龙进度，已暂停");
        boolean killed=proof.join();proof=null;
        if(!j.baseline && killed)throw new IllegalStateException("该角色已有击龙进度，请用新的生存存档发起挑战");
        if(j.dragon&&!killed)throw new IllegalStateException("本地记录与游戏进度不符，已暂停");
        if(!j.baseline){j.baseline=true;j.event(m,"开始时未获得原版击龙进度");}
        if(!j.dragon&&killed&&m.level.dimension()==Level.END&&step instanceof EndFight){
            j.dragon=true;j.event(m,"检测到新获得的原版击龙进度");
        }
    }
    String upcoming(){return planned.isEmpty()?"等待模型决定":planned.getFirst();}
    String hud(){return label+" · "+(step==null?"检查现场":step.status())+" · 请求 "+j.recorder.calls;}
    CompletableFuture<?> pending(){return step instanceof RunAdvisor r?r.pending():null;}
    boolean mining(){return step!=null&&step.mining();}
    boolean ownsScreen(Minecraft m){return step!=null&&step.ownsScreen(m);}
    private void release(Minecraft m){
        var old=step;step=null;
        if(old!=null)old.cancel(m);
    }
    private void interrupt(Minecraft m){
        if(step instanceof GateRoute gate){
            gate.suspend(m);suspended=gate;resumePhase=label;step=null;
        }else release(m);
    }
    void close(Minecraft m,String why){
        try{release(m);}finally{
            j.event(m,why);j.recorder.write(m,j,"stop",why);Journal.flush();
        }
    }
    private void start(Minecraft m,String phase,RunStep next){
        step=next;label=phase;actionHealth=m.player.getHealth();
        if(RunRecorder.progression(m)&&next instanceof Combat)progressionCombatStart=j.ticks;
        if(!(next instanceof RunAdvisor)){
            if(RunRecorder.progression(m))j.recorder.progressionActionCode(action);
            j.recorder.stage(m,j,RunGuide.stage(m,j).name());j.recorder.write(m,j,"action",phase);
        }
        if(phase.equals("定位末地要塞"))j.stronghold=true;
        if(!j.phase.equals(phase)){j.phase=phase;j.event(m,phase);}
        Pilot.notice(m,phase+" · J 急停");
    }
    static boolean victory(boolean marked,boolean leftByPortal,boolean died,boolean overworld){
        return marked&&leftByPortal&&!died&&overworld;
    }
    String tick(Minecraft m){
        if(m.getSingleplayerServer()!=server || server.isPublished())return "已离开此单人存档，通关暂停";
        var screen=m.gui.screen();
        if(screen instanceof WinScreen win){
            if(!j.dragon||!j.exitStarted)return "未能核实击龙与出口进度";
            if(!winning){winning=true;j.credits=true;j.event(m,"已进入返回门，检测到终末之诗");win.onClose();}
            if(++waiting>1200)return "等待终末之诗结束超时";
            return null;
        }
        if(screen instanceof LevelLoadingScreen || m.player==null||m.level==null||m.gameMode==null){
            if(++waiting>1800)return "等待维度加载超时";
            return null;
        }
        if(!player.equals(m.player.getUUID()))return "游戏角色已切换，通关暂停";
        if(screen!=null&&!(screen instanceof DeathScreen)&&!ownsScreen(m))return "已打开其他菜单，挑战暂停";
        if(m.gui.overlay()!=null||m.isPaused())return null;
        var p=m.player;
        if(!p.isAlive()||screen instanceof DeathScreen){
            if(!respawning){
                j.recorder.write(m,j,"interrupted","死亡中断 "+label);
                planned.clear();suspended=null;release(m);respawning=true;j.departing=null;j.deaths++;j.exitStarted=false;j.credits=false;
                j.death=new Journey.Point(p.blockPosition());j.deathWorld=m.level.dimension().identifier().toString();
                j.event(m,"已记录死亡地点，等待重生");waiting=0;
            }
            if(server.isHardcore()||j.deaths>=8)return "死亡次数已达保护上限，挑战暂停";
            if(++waiting==32 || waiting==120)p.respawn();
            if(waiting>600)return "重生超时";
            return null;
        }
        check(m);
        if(respawning){respawning=false;delay=30;leg=0;fortress=false;j.event(m,"已重生，重新检查背包");}
        if(p.isPassenger())return "角色正在乘坐载具，已暂停";
        waiting=0;j.ticks++;
        if(j.ticks%10==0&&m.level.dimension()==Level.NETHER&&!action.equals("home")&&!label.equals("返回主世界"))j.rememberNether(m);
        if(j.ticks%200==0){j.save();j.recorder.write(m,j,"snapshot",action);}
        if(Journal.unhealthy())return "写入记录失败，挑战暂停";
        verify(m);
        if(!j.baseline||proof!=null&&j.ticks<10)return null;
        String dim=m.level.dimension().identifier().toString();
        if(!dim.equals(j.dimension)){
            boolean leftEnd=j.dimension.equals("minecraft:the_end");
            planned.clear();suspended=null;release(m);fortress=false;recent.clear();
            j.arrived(m);j.dimension=dim;delay=30;
            Atlas.load(m);
            if(!j.crossings.isEmpty())Atlas.mark(m,"入口"+j.crossings.size(),p.blockPosition(),false);
            if(m.level.dimension()==Level.NETHER){
                j.netherEntry=new Journey.Point(p.blockPosition());j.netherGate=null;j.netherTrail.clear();
            }
            if(m.level.dimension()==Level.END){j.exitStarted=false;j.credits=false;}
            if(victory(j.dragon,leftEnd&&j.exitStarted&&(j.credits||nearExit),!p.isAlive(),m.level.dimension()==Level.OVERWORLD)){
                j.finished=true;j.phase="已通关";
                if(test.isEmpty())return "通关已验证 · 击败末影龙并经出口返回主世界";
            }
            j.event(m,"进入 "+dim);
            j.recorder.write(m,j,"transition","进入 "+dim);
        }
        if(j.exitStarted&&m.level.dimension()==Level.END && j.ticks%3==0){
            for(var q:BlockPos.withinManhattan(p.blockPosition(),2,2,2))
                if(m.level.getBlockState(q).is(Blocks.END_PORTAL)){nearExit=true;break;}
        }
        if(delay-->0)return null;
        try{
            if(!p.onGround()&&step==null&&!p.isInWater())return null;
            boolean crossing=step instanceof WaterCrossing || step instanceof GateRoute gate&&gate.swimming();
            // Ordinary food hunting may otherwise turn into a hostile-mob battle inside Combat.tick.
            if(RunRecorder.progression(m)&&advisor!=null&&step instanceof Combat&&Set.of("food","eat").contains(action)
                    &&(Combat.threat(m)||p.getHealth()<actionHealth
                    ||action.equals("food")&&(j.ticks-progressionCombatStart>=600||p.getHealth()<14||p.getFoodData().getFoodLevel()<9))){
                planned.clear();release(m);
                j.recorder.write(m,j,"interrupted",action+" · 自然食物操作保护：风险变化或狩猎时限，重新检查");
                return null;
            }
            if(advisor==null&&!crossing&&p.isInWater()&&m.level.dimension()==Level.OVERWORLD&&!(step instanceof PoolCaster)){
                interrupt(m);start(m,"寻找安全上岸点",new WaterCrossing(p.blockPosition()));return null;
            }
            if(advisor!=null&&step!=null&&!(step instanceof RunAdvisor||step instanceof Emergency||step instanceof WaterCrossing)&&Vitals.emergency(m)&&!crossing&&!ownsScreen(m)){
                planned.clear();release(m);j.recorder.write(m,j,"interrupted","环境风险变化，重选应急操作");return null;
            }
            if(advisor!=null&&step!=null&&!(step instanceof RunAdvisor||step instanceof Combat||step instanceof EndFight||step instanceof Emergency||step instanceof LabObservation)
                    &&!crossing&&(p.getHealth()<actionHealth||j.ticks%10==0&&!(step instanceof SafeExit)&&Combat.threat(m))){
                planned.clear();release(m);j.recorder.write(m,j,"interrupted",action+" 受到攻击，等待模型重选");return null;
            }
            if(advisor==null&&!crossing&&!(step instanceof Combat || step instanceof EndFight) && j.ticks%5==0 && !ownsScreen(m)){
                if(Combat.threat(m)){interrupt(m);start(m,"应对威胁",new Combat("defend",1));}
                else if((p.getFoodData().getFoodLevel()<=14||p.getHealth()<16)&&Combat.canEat(m)){
                    interrupt(m);start(m,"补充饱食度",new Combat("eat",1));
                }
            }
            if(advisor==null && --cleanup<=0 && (step==null||step instanceof Quarry&&!step.mining()) && p.onGround()&&m.gui.screen()==null){
                cleanup=20;
                if(makeSpace(m)){delay=4;return null;}
            }
            if(step==null){
                if(advisor==null){choose(m);return null;}
                if(!planned.isEmpty()){
                    var key=planned.removeFirst();
                    var current=options(m);
                    var task=current.get(key);
                    if(task!=null&&p.onGround()&&!p.isInWater()&&!Combat.threat(m)&&p.getHealth()>=14
                            &&p.getFoodData().getFoodLevel()>12&&!current.containsKey("return")&&!current.containsKey("retrieve")){
                        action=label=key;j.recorder.write(m,j,"queued",key);task.run().run();return null;
                    }
                    planned.clear();j.recorder.write(m,j,"interrupted","后续动作条件变化 "+key);
                }
                if(j.recorder.calls>=Math.min(Control.cfg.limit(),test.isEmpty()?128:32))return "本轮请求已达上限，暂停 · 未作额外判定";
                var names=new LinkedHashMap<String,String>();
                options(m).forEach((key,value)->names.put(key,value.description()));
                names.keySet().removeIf(k->blocked.getOrDefault(k,0)>=2);
                if(test.startsWith("A09 ")){
                    if(test.startsWith("A09 空手")){
                        boolean upgrade=test.startsWith("A09 空手升级");
                        if(count(m,upgrade?"stone_pickaxe":"wooden_pickaxe")>0||j.recorder.calls>=10)reviewing=true;
                        if(!reviewing){
                            names.keySet().retainAll(Set.of("pause","defend","wood","planks","wooden_pickaxe","mine_stone_material","stone_pickaxe"));
                            if(!upgrade){names.remove("mine_stone_material");names.remove("stone_pickaxe");}
                        }
                    }else{
                        if(count(m,"log")>=2||j.recorder.calls>=7)reviewing=true;
                        if(!reviewing)names.keySet().retainAll(Set.of("pause","defend","stone_axe","wood"));
                    }
                }
                if(test.equals(Reports.LIGHT)){
                    int logs=Workshop.usable(m,"log"),boards=Workshop.usable(m,"planks");
                    boolean fuel=Workshop.usable(m,"fuel")>0,lit=Workshop.usable(m,"torch")>0;
                    if(logs>=5||fuel&&(boards+4*logs>=2||count(m,"stick")>0)||lit)names.remove("wood");
                    if(boards>=4||logs<=1&&!fuel&&boards>0||lit)names.remove("planks");
                    if(fuel||lit)names.remove("charcoal");
                    if(lit)names.remove("torch");
                    if(logs*4+boards<4&&!Workshop.nearTable(m)&&count(m,"crafting_table")==0)names.remove("furnace");
                    if(j.recorder.hasTorchEvent()&&!Combat.threat(m))reviewing=true;
                }
                if(test.startsWith("T03 模拟请求中断复核")||test.startsWith("Q04 观察")||test.startsWith("Q06 观察"))reviewing=true;
                var verdicts=Set.of("pass","fail","inconclusive");
                if(!test.isEmpty()&&(reviewing||j.recorder.calls==Math.min(32,Control.cfg.limit())-1))names.keySet().retainAll(verdicts);
                else if(test.equals(Reports.FOREST)||test.equals(Reports.LIGHT)){
                    names.keySet().removeAll(verdicts);
                    if(test.equals(Reports.LIGHT))names.keySet().removeIf(k->!Set.of("wood","planks","furnace","charcoal","torch","place_torch","dark_ore","pause","defend","eat","retrieve","shore").contains(k)&&!k.startsWith("pickup_"));
                    if(names.size()==1||j.recorder.calls>=16||test.equals(Reports.FOREST)&&j.recorder.calls>=8)names.put("review","结束采样，将已收集证据交给你复核");
                }
                start(m,test.isEmpty()?"等待模型决策":"等待模型验收",new RunAdvisor(advisor,j,names,test));
                return null;
            }
            if(j.ticks%20==0)Pilot.notice(m,label+" · "+step.status()+
                (step instanceof Quarry?" · 光 "+MineLight.light(m)+" / 火把 "+count(m,"torch"):"")+" · J 停止");
            boolean finishedStep=step.tick(m);
            if(step instanceof Gather gather&&!gather.harvest.isEmpty()){
                for(var e:gather.harvest)j.recorder.write(m,j,"felled",e);
                gather.harvest.clear();
            }
            if(!finishedStep)return null;
            if(step instanceof EndFight&&!j.dragon){
                if(++quiet>600)return "已发现出口，未获得本次原版击龙进度";
                if(proof==null)proof=advancement();
                return null;
            }
            if(step instanceof RunAdvisor review){
                action=review.decision();release(m);
                if(action.equals("review")){reviewing=true;return null;}
                if(action.equals("pause"))return "模型选择暂停";
                if(!test.isEmpty()&&Set.of("pass","fail","inconclusive").contains(action)){
                    String verdict=switch(action){case "pass"->"通过";case "fail"->"未通过";default->"证据不足";};
                    j.lastAdvice="模型验收 · "+verdict;
                    j.recorder.write(m,j,"verdict",action);
                    return j.lastAdvice;
                }
                var selected=options(m).get(action);
                if(selected==null){
                    j.recorder.write(m,j,RunRecorder.progression(m)?"request_cancelled":"interrupted",action+" 条件已变化，未执行");
                    delay=10;return null;
                }
                planned.addAll(review.planned());
                label=action;selected.run().run();return null;
            }
            if(step instanceof LabObservation||step instanceof FacilityCheck&&test.startsWith("Q04 采样")){release(m);return "隔离观察结束";}
            if(label.equals("寻找下界要塞"))fortress=true;
            if(label.equals("回收物资")){j.death=null;leg=0;}
            if(!(step instanceof Navigator)&&!label.equals("应对威胁")&&!label.equals("寻找下界要塞"))failed=0;
            release(m);delay=6;j.event(m,"已执行 "+label);
            blocked.clear();again=0;lastFailure="";
            j.recorder.write(m,j,"result",action+" · "+label+" 已结束");
            return null;
        }catch(IllegalStateException ex){
            var old=step;
            String why=ex.getMessage()==null?"执行受阻":ex.getMessage();
            Recovery.note(m,why);planned.clear();release(m);j.failures++;j.event(m,label+" · "+why);
            if(RunRecorder.progression(m)&&old instanceof RunAdvisor)
                j.recorder.write(m,j,"request_cancelled","模型回复/请求未执行宏动作 · "+why);
            else if(RunRecorder.progression(m)&&action.equals("food")&&why.equals("自然狩猎遇到威胁，停止狩猎"))
                j.recorder.write(m,j,"interrupted",action+" · "+why);
            else j.recorder.write(m,j,"failure",action+" · "+why);
            if(old instanceof RunAdvisor&&why.equals("现场变化，已废弃回复")){delay=6;return null;}
            if(old instanceof RunAdvisor&&why.startsWith("模型请求已取消"))return "请求已取消，已释放控制";
            if(old instanceof RunAdvisor){j.lastAdvice=why;return "模型请求暂停 · "+why;}
            if(!action.isEmpty()&&!Set.of("defend","eat","shore","douse","thaw","retreat").contains(action))blocked.merge(action,1,Integer::sum);
            if(why.equals(lastFailure))again++;else again=0;
            lastFailure=why;
            if(++failed>36||again>14||why.contains("背包已满")||why.contains("请留出背包空间")||why.contains("鼠标"))
                return "挑战暂停 · "+why;
            if(advisor!=null){delay=12;return null;}
            if(label.equals("回收物资")||label.equals("返回死亡地点")){j.death=null;delay=10;return null;}
            if(m.level.dimension()==Level.NETHER){
                fortress=false;
                delay=old instanceof Combat?60:18;
            }else if(m.level.dimension()==Level.OVERWORLD && p.onGround()){
                if(why.contains("原木") && old instanceof Workshop)start(m,"补充木材",new Gather(count(m,"log")+4,true).whole());
                else if(old instanceof Navigator || old instanceof Gather || old instanceof Combat ||
                        old instanceof Quarry || old instanceof PoolCaster || old instanceof GateRoute || why.contains("空地")||why.contains("放置")){
                    roam(m,old instanceof Gather);
                }else delay=20;
            }else delay=12;
            return null;
        }
    }

    // Rebuilt after every answer so an outdated choice cannot start a different operation.
    private Map<String,Option> options(Minecraft m){
        var out=availableOptions(m);
        if(Vitals.emergency(m)&&!test.startsWith("T03 ")&&!test.equals(Reports.FOREST)){
            out.keySet().retainAll(Set.of("pause","pass","fail","inconclusive","shore","defend","base","return","home"));
            if(Emergency.canPour(m))out.put("douse",new Option("在安全地面用水桶灭火并尝试回收",()->start(m,"应急灭火",new Emergency("douse"))));
            if(m.player.getTicksFrozen()>30)out.put("thaw",new Option("离开细雪",()->start(m,"离开细雪",new Emergency("thaw"))));
            if(m.player.isUnderWater())out.put("shore",new Option("上浮换气并上岸",()->start(m,"换气",new WaterCrossing(m.player.blockPosition()))));
            var exits=Recovery.exits(m);
            if(!exits.isEmpty()&&!m.player.isOnFire()&&!m.player.isUnderWater())out.put("retreat",new Option("退至复核路标",()->start(m,"撤退",new Atlas.Travel(exits.getFirst(),0))));
            return out;
        }
        if(out.containsKey("defend")&&m.level.dimension()!=Level.END){
            out.keySet().retainAll(Set.of("pause","pass","fail","inconclusive","defend","shore","home","return","base"));
            if(trialField(m)){
                var escape=escapePath(m);
                if(!escape.isEmpty())out.put("evade",new Option("沿核验平地避险",()->start(m,"短程安全撤离",new SafeExit(m,escape))));
            }
            return out;
        }
        int required=Combat.returnMeals(m),food=Combat.availableFood(m);
        boolean low=m.player.getHealth()<10||m.player.getFoodData().getFoodLevel()<=6;
        if(low||required>0&&food<=required){
            out.keySet().removeIf(k->k.startsWith("mine_")||Set.of("explore","nether","stronghold","fortress","blaze_rod","dragon","ender_pearl").contains(k));
            if(low)out.keySet().removeAll(Set.of("wood","arrow","feather","string"));
            if(!low&&m.player.getHealth()>=18&&m.player.getFoodData().getFoodLevel()>=16)out.remove("eat");
        }
        return out;
    }
    private Map<String,Option> availableOptions(Minecraft m){
        var out=new LinkedHashMap<String,Option>();
        out.put("pause",new Option("暂停",()->{}));
        if(!test.isEmpty()){
            out.put("pass",new Option("验收通过",()->{}));
            out.put("fail",new Option("验收未通过",()->{}));
            out.put("inconclusive",new Option("证据不足",()->{}));
        }
        if(test.startsWith("Q04 采样")&&Control.lab(m)&&"lab-furnace".equals(System.getProperty("pilot.run"))){
            out.keySet().removeAll(Set.of("pass","fail","inconclusive"));
            out.put("inspect",new Option("核对双炉进料、燃料和成品",()->{
                var q=m.player.blockPosition().south(4);
                start(m,"双炉观察",new FacilityCheck(m,new FacilityCheck.Unit(4,q.getX(),q.getY(),q.getZ(),net.minecraft.core.Direction.SOUTH.get2DDataValue())));
            }));return out;
        }
        if(test.startsWith("Q06 采样")&&Control.lab(m)){
            out.keySet().removeAll(Set.of("pass","fail","inconclusive"));
            out.put("observe",new Option("击杀隔离靶怪，观察漏斗和经验",()->start(m,"观察收集口",new LabObservation())));return out;
        }
        if(j.finished||test.startsWith("Q04 观察")||test.startsWith("Q06 观察")||test.startsWith("T03 模拟请求中断复核")||test.startsWith("T03 断流触发"))return out;
        var p=m.player;
        var nearbyDrops=m.level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,p.getBoundingBox().inflate(14,6,14),e->e.isAlive()&&p.distanceToSqr(e)<210&&DropPickup.fits(m,e));
        nearbyDrops.stream().map(e->SurvivalHands.item(e.getItem())).filter(id->id.matches("[a-z0-9_]{1,48}"))
            .distinct().sorted().limit(8).forEach(id->{
                int want=count(m,id)+1;
                out.put("pickup_"+id,new Option("拾取地面 "+id,()->start(m,"拾取 "+id,new FieldSkills.Collect(id,want))));
            });
        if(test.equals(Reports.FOREST)||test.matches(".*(只捡|只拾取|只许捡).*")){
            if(test.contains("原木"))out.keySet().removeIf(k->k.startsWith("pickup_")&&!k.endsWith("_log"));return out;
        }
        if(!test.isEmpty()&&j.recorder.calls<=32)addTestOptions(m,out);
        if(test.equals(Reports.LIGHT)&&count(m,"torch")>0&&!MineLight.dark(m)){
            var ore=GateRoute.nearest(m,b->b.is(Blocks.IRON_ORE),1,Set.of(),q->q.distSqr(p.blockPosition())<18*18);
            if(ore!=null&&ore.distSqr(p.blockPosition())>4&&m.level.getBrightness(net.minecraft.world.level.LightLayer.BLOCK,ore.above())<=5&&!m.level.canSeeSky(ore.above()))
                out.put("dark_ore",new Option("靠近已发现的暗矿石",()->start(m,"前往暗矿",new Navigator(ore,2))));
        }
        if(Care.sick(m)&&count(m,"milk_bucket")>0&&!p.isUnderWater()&&!p.isOnFire())out.put("cure",new Option("喝牛奶清除全部效果，含增益",()->start(m,"清除异常状态",new Care("milk",1))));
        if(Combat.canEat(m))out.put("eat",new Option("进食",()->start(m,"进食",new Combat("eat",1))));
        if(Combat.threat(m))out.put("defend",new Option("自卫",()->start(m,"应对威胁",new Combat("defend",1))));
        if(j.death!=null&&j.dimension.equals(j.deathWorld)&&j.deaths<=4&&!Combat.threat(m))out.put("recover",new Option("回收掉落",()->recover(m)));
        if(m.level.dimension()==Level.END){
            if(!j.dragon)out.put("dragon",new Option("清水晶与击龙",()->start(m,"末地决战",new EndFight())));
            else out.put("exit",new Option("走返回门",()->{j.exitStarted=true;start(m,"穿过末地返回门",new GateRoute("exit"));}));
            return out;
        }
        int eyes=count(m,"ender_eye"),rods=rodsRequired(eyes,count(m,"blaze_powder"));
        if(m.level.dimension()==Level.NETHER){
            out.put("fortress",new Option("寻找下界要塞",()->start(m,"寻找下界要塞",new GateRoute("fortress"))));
            if(count(m,"blaze_rod")<rods)out.put("blaze_rod",new Option("收集烈焰棒至"+rods,()->hunt(m,"blaze_rod",rods)));
            out.put("home",new Option("返回主世界",()->start(m,"返回主世界",new GateRoute("home",j.netherEntry==null?null:j.netherEntry.pos()))));
            return out;
        }
        if(m.level.dimension()!=Level.OVERWORLD)return out;
        if(!m.level.isBrightOutside()&&count(m,"oak_door")>0&&count(m,"torch")>0&&count(m,"cobblestone")>=23)
            out.put("shelter",new Option("在空地搭临时避难所",()->start(m,"搭建避难所",new Shelter())));
        if(Atlas.load(m).places.containsKey("家"))out.put("base",new Option("返回记录的家",()->start(m,"返回基地",new Atlas.Travel(Atlas.at(m,"家"),1))));
        if(p.getHealth()<10||p.getFoodData().getFoodLevel()<7){
            out.entrySet().removeIf(e->e.getKey().startsWith("pickup_"));
            if(p.isInWater())out.put("shore",new Option("上岸",()->start(m,"寻找安全上岸点",new WaterCrossing(p.blockPosition()))));
            if(Combat.canEat(m)||Combat.threat(m))return out;
        }
        if(p.isInWater())out.put("shore",new Option("上岸",()->start(m,"寻找安全上岸点",new WaterCrossing(p.blockPosition()))));
        var back=Quarry.pendingReturn(m);
        if(back!=null)out.put("return",new Option("沿矿道返回",()->start(m,"沿矿道返回",back)));
        var pending=Smelter.pendingRecovery(m);
        if(pending!=null)out.put("retrieve",new Option("取回中断的熔炼",()->start(m,"取回熔炼物资",pending)));
        out.put("explore",new Option("探索新资源点",()->roam(m,false)));
        boolean axeLab=test.startsWith("A09 ");
        int stock=Workshop.usable(m,"log"),timber=stock*4+Workshop.usable(m,"planks");
        boolean equipped=Gather.bestAxe(m)>=0;
        int overhead=(Workshop.usable(m,"stick")>=2?0:2)+(Workshop.nearTable(m)||Workshop.usable(m,"crafting_table")>0?0:4);
        boolean stoneReady=Workshop.usable(m,"stone_material")>=3&&timber>=overhead;
        if(test.isEmpty()&&equipped&&stoneReady&&count(m,"stone_axe")==0&&count(m,"wooden_axe")>0
            &&missing(m,"iron_axe","diamond_axe","netherite_axe","copper_axe"))
            out.put("stone_axe",new Option("把木斧升级为石斧",()->craft(m,"stone_axe",1)));
        if((test.isEmpty()||axeLab)&&!equipped){
            if(stoneReady&&count(m,"stone_axe")==0)out.put("stone_axe",new Option("先合成石斧，再整树采木",()->craft(m,"stone_axe",1)));
            else if(timber>=overhead+3&&count(m,"wooden_axe")==0)out.put("wooden_axe",new Option("用木板和木棍制木斧",()->craft(m,"wooden_axe",1)));
        }
        if(!test.isEmpty()&&!axeLab||axeLab&&(equipped||test.startsWith("A09 空手"))||test.isEmpty()&&stock<6&&(timber<24||stock<2)
            &&(equipped||!out.containsKey("stone_axe"))&&!out.containsKey("wooden_axe"))
            out.put("wood",new Option(equipped?"持斧采完整树干":"徒手采第一棵树",()->start(m,"采集原木",new Gather(count(m,"log")+(axeLab?2:test.isEmpty()?(equipped?5:3):6),true).whole())));
        int logs=Workshop.usable(m,"log"),boards=Workshop.usable(m,"planks"),stone=count(m,"stone_material");
        int fuel=Workshop.usable(m,"fuel"),torches=Workshop.usable(m,"torch"),iron=count(m,"iron_ingot");
        boolean furnace=Smelter.nearby(m)||count(m,"furnace")>0;
        if(logs>0)out.put("planks",new Option("转1原木为木板",()->craft(m,"planks",count(m,"planks")+4)));
        if(!furnace&&stone>=8)out.put("furnace",new Option("制作熔炉",()->craft(m,"furnace",1)));
        int stickReserve=Workshop.usable(m,"stick")>0?0:2;
        int smeltable=Math.min(4,Math.min(logs,boards));
        while(smeltable>0&&boards-smeltable+4*(logs-smeltable)<stickReserve)smeltable--;
        if(furnace&&smeltable>0){
            int batch=smeltable;
            out.put("charcoal",new Option("木板烧"+batch+"原木",()->start(m,"烧制木炭",new Smelter("log","charcoal",count(m,"charcoal")+batch))));
        }
        int availableSticks=Workshop.usable(m,"stick")+4*((boards+logs*4)/2);
        if(fuel>0&&availableSticks>0){
            int batch=Math.min(Math.min(fuel,availableSticks),Math.max(1,(RunGuide.STOCK-torches+3)/4));
            out.put("torch",new Option("合成"+batch*4+"火把",()->craft(m,"torch",count(m,"torch")+batch*4)));
        }
        if(torches>0&&MineLight.dark(m))out.put("place_torch",new Option("在暗处放火把",()->start(m,"照亮当前位置",new RunStep(){
            final MineLight lamp=new MineLight();final int before=j.torchesPlaced;
            public String status(){return lamp.status();}
            public void cancel(Minecraft client){lamp.cancel(client);}
            public boolean tick(Minecraft client){
                if(j.torchesPlaced>before)return true;
                if(!lamp.tick(client,null))throw new IllegalStateException("未确认火把放置");
                return false;
            }
        })));
        if(RunAdvisor.rawFood(m)&&furnace)out.put("cook",new Option("烤熟食物",()->meal(m,0)));
        if(count(m,"raw_iron")>0&&furnace)out.put("smelt",new Option("熔铁至多8块",()->cook(m,"raw_iron","iron_ingot",iron+Math.min(8,count(m,"raw_iron")))));
        if(!Quarry.hasPick(m)&&logs*4+boards>=3)out.put("wooden_pickaxe",new Option("做木镐",()->craft(m,"wooden_pickaxe",1)));
        if(Quarry.hasPick(m)&&back==null){
            var ores=new LinkedHashMap<String,Integer>();
            ores.put("stone_material",test.startsWith("A09 空手升级")?3:stone<12?12:Math.min(128,stone+24));ores.put("coal",count(m,"coal")+3);
            ores.put("flint",count(m,"flint")+4);
            if(!missing(m,"stone_pickaxe","iron_pickaxe","diamond_pickaxe","netherite_pickaxe"))ores.put("raw_iron",count(m,"raw_iron")+8);
            if(!missing(m,"iron_pickaxe","diamond_pickaxe","netherite_pickaxe"))ores.put("diamond",3);
            if(!missing(m,"diamond_pickaxe","netherite_pickaxe"))ores.put("obsidian",10);
            ores.forEach((id,n)->{if(n>count(m,id)&&n<=256)out.put("mine_"+id,new Option("挖至"+n,()->mine(m,id,n)));});
        }
        var craftable=new LinkedHashSet<String>();
        if(stone>=3&&count(m,"stone_pickaxe")<3)craftable.add("stone_pickaxe");
        if(stone>=2)craftable.add("stone_sword");
        if(iron>=3){craftable.add("iron_pickaxe");if(count(m,"water_bucket")==0)craftable.add("bucket");}
        if(iron>=2)craftable.add("iron_sword");
        if(iron>=1&&count(m,"flint")>0)craftable.add("flint_and_steel");
        if(count(m,"diamond")>=3)craftable.add("diamond_pickaxe");
        if(count(m,"string")>=3)craftable.add("bow");
        for(var a:SUIT)if(p.getItemBySlot(a.slot).isEmpty()){
            if(count(m,a.id)>0)out.put("wear_"+a.id,new Option("穿戴",()->start(m,"穿戴 "+a.id,new Wear(a))));
            else if(iron>=a.iron)craftable.add(a.id);
        }
        for(var id:craftable)if(count(m,id)==0||id.equals("stone_pickaxe"))
            out.put(id,new Option("制作一件",()->craft(m,id,count(m,id)+1)));
        int arrows=Math.min(8,Math.min(count(m,"flint"),count(m,"feather")));
        if(arrows>0)out.put("arrows",new Option("制箭",()->craft(m,"arrow",count(m,"arrow")+4*arrows)));
        for(var id:List.of("food","feather","string","arrow","ender_pearl")){
            int n=switch(id){case "food"->Combat.foodCount(m)+4;case "string"->3;default->count(m,id)+3;};
            if(n>count(m,id))out.put(id,new Option("狩猎收集至"+n,()->hunt(m,id,n)));
        }
        if(count(m,"bucket")>0)out.put("water",new Option("取水",()->start(m,"准备落地用水",new PoolCaster())));
        if(p.getHealth()>=14&&p.getFoodData().getFoodLevel()>=14&&Combat.foodCount(m)>=3&&count(m,"flint_and_steel")>0
            &&(GateRoute.nearNetherGate(m)!=null||count(m,"obsidian")>=10))
            out.put("nether",new Option("进入下界",()->{j.portal=new Journey.Point(p.blockPosition());start(m,"进入下界",new GateRoute("nether"));}));
        int batch=Math.min(count(m,"ender_pearl"),count(m,"blaze_powder")+2*count(m,"blaze_rod"));
        if(batch>0)out.put("eyes",new Option("制作末影之眼",()->craft(m,"ender_eye",eyes+batch)));
        if(eyes>0||GateRoute.nearExit(m)!=null)out.put("stronghold",new Option("追踪要塞并入末地",()->start(m,"定位末地要塞",new GateRoute("stronghold"))));
        return out;
    }
    private void addTestOptions(Minecraft m,Map<String,Option> out){
        if(test.contains("剪羊毛"))addTestSkill(m,out,"shear","sheep",1);
        if(test.contains("挤奶"))addTestSkill(m,out,"milk","cow",1);
        if(test.contains("整理背包"))addTestSkill(m,out,"sort","bag",1);
        if(test.matches("(?s).*(钓鱼|钓一|fish).*"))addTestSkill(m,out,"fish","fish",1);
        if(test.matches("(?s).*(睡觉|过夜|sleep).*"))addTestSkill(m,out,"act","sleep",1);
        if(test.matches("(?s).*(农田|收割|收获|种田|收菜|农场|farm|harvest).*"))
            for(String id:List.of("wheat","carrot","potato","beetroot","nether_wart","sugar_cane"))addTestSkill(m,out,"farm",id,1);
        if(test.matches("(?s).*(喂|繁殖|跟随|跟着|follow|feed|breed).*"))
            for(String id:List.of("cow","sheep","pig","chicken","rabbit","goat","horse")){
                addTestSkill(m,out,"feed",id,1);
                if(Navigator.enhanced())addTestSkill(m,out,"follow",id,10);
            }
        if(test.matches("(?s).*(铜|金矿|青金石|红石|绿宝石|挖矿).*")&&Quarry.hasPick(m))
            for(String id:List.of("raw_copper","raw_gold","redstone","lapis_lazuli","emerald"))
                addTestSkill(m,out,"mine",id,count(m,id)+1);
    }
    private void addTestSkill(Minecraft m,Map<String,Option> out,String op,String id,int n){
        var d=Directive.make(op,id,n);
        if(d.valid()&&FieldSkills.allowed(test,d))out.put(op+"_"+id,new Option(op+" "+id+" "+n,
            ()->start(m,op+" "+id,FieldSkills.create(m,d))));
    }
    // Trial only: follow a short checked line away from the observed threat. Never pursue or attack.
    private static List<BlockPos> escapePath(Minecraft m){
        var p=m.player;var e=Combat.danger(m);
        if(e==null||!p.onGround()||p.isInWater()||Vitals.emergency(m)||p.getHealth()<18
                ||p.getFoodData().getFoodLevel()<15||p.distanceToSqr(e)<25||Quarry.pendingReturn(m)!=null)return List.of();
        var start=p.blockPosition();var grid=new Navigator.Terrain(m.level);
        if(!grid.stand(start))return List.of();
        List<BlockPos> best=List.of();double score=0;
        for(var dir:net.minecraft.core.Direction.Plane.HORIZONTAL){
            var path=new ArrayList<BlockPos>();var prev=start;
            double before=prev.distSqr(e.blockPosition());
            for(int i=1;i<=8;i++){
                var q=prev.relative(dir);
                if(!grid.stand(q)||!grid.transition(prev,q)||!grid.open(q)||!grid.open(q.above())
                    ||!m.level.getBlockState(q.below()).isCollisionShapeFullBlock(m.level,q.below())
                    ||q.distSqr(e.blockPosition())<=prev.distSqr(e.blockPosition())+1)break;
                path.add(q);prev=q;
            }
            double gain=prev.distSqr(e.blockPosition())-before;
            if(path.size()>=4&&gain>score){score=gain;best=List.copyOf(path);}
        }
        return best;
    }
    private static final class SafeExit implements RunStep{
        private final Navigator nav;private final int enemy;private final float hp;
        private int ticks;
        SafeExit(Minecraft m,List<BlockPos> path){
            var e=Combat.danger(m);
            if(e==null||path.isEmpty())throw new IllegalStateException("撤离路径已变化");
            enemy=e.getId();hp=m.player.getHealth();nav=Navigator.localRoute(m,path);
        }
        public boolean tick(Minecraft m){
            var e=Combat.danger(m);var p=m.player;
            if(++ticks>110||p.getHealth()<hp||p.getHealth()<18||p.getFoodData().getFoodLevel()<14
                ||Vitals.emergency(m)||!p.onGround()||p.isInWater()||e!=null&&(e.getId()!=enemy||p.distanceToSqr(e)<16))
                throw new IllegalStateException("撤离保护：风险、落脚点或威胁变化");
            return e==null||nav.tick(m);
        }
        public void cancel(Minecraft m){nav.cancel(m);}
        public String status(){return "沿已核验平地撤离";}
    }
    // Optional secondary score among positions already admitted by the ordinary safe BFS.
    // These features match field_forecast.py and fit_terrain.py. No new block is loaded.
    private static final class GroundScore {
        String schema;boolean enabled;double bias;double[] mean,scale,weights;
        String[] feature_names;
        static GroundScore load(Minecraft m){
            if(!trialField(m)||!Boolean.getBoolean("pilot.canopyTrial")||!Boolean.getBoolean("pilot.terrainScore"))return null;
            try{
                var data=java.nio.file.Files.readAllBytes(m.gameDirectory.toPath().resolve("terrain-model.json"));
                String sha=java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(data));
                if(!sha.equals(System.getProperty("pilot.terrainSha")))throw new IllegalArgumentException("terrain digest");
                var net=new com.google.gson.Gson().fromJson(new String(data,java.nio.charset.StandardCharsets.UTF_8),GroundScore.class);
                if(!"kaixin-terrain-v1".equals(net.schema)||!net.enabled||net.weights.length!=9||net.scale.length!=9||net.mean.length!=9
                    ||!Arrays.equals(net.feature_names,new String[]{"safe_neighbors","lowest_step","open_sky","forest_type","on_canopy","loose_sand","dry_biome","snow_ice","air_below"}))
                    throw new IllegalArgumentException("terrain schema");
                return net;
            }catch(Exception e){throw new IllegalStateException("地形模型校验失败",e);}
        }
        double score(Minecraft m,Navigator.Terrain grid,BlockPos pos){
            int neighbors=0,lowest=0;
            for(var dir:net.minecraft.core.Direction.Plane.HORIZONTAL){
                var q=pos.relative(dir);
                if(!m.level.isLoaded(q))continue;
                if(!grid.stand(q))q=grid.stand(q.above())?q.above():q.below();
                if(grid.stand(q)&&grid.transition(pos,q)){neighbors++;lowest=Math.min(lowest,q.getY()-pos.getY());}
            }
            String biome=m.level.getBiome(pos).unwrapKey().map(k->k.identifier().toString()).orElse("");
            String floor=Pilot.block(m,pos.below());
            double[] x={neighbors/4.,lowest,m.level.canSeeSky(pos)?1:0,
                biome.contains("forest")||biome.contains("taiga")||biome.contains("jungle")||biome.contains("grove")?1:0,
                floor.endsWith("_leaves")?1:0,floor.endsWith("sand")?1:0,
                biome.contains("desert")||biome.contains("badlands")||biome.contains("beach")?1:0,
                floor.contains("ice")||floor.contains("snow")?1:0,floor.equals("minecraft:air")?1:0};
            double value=bias;
            for(int i=0;i<9;i++)value+=weights[i]*Math.clamp((x[i]-mean[i])/scale[i],-3.,3.);
            return 1./(1.+Math.exp(-value));
        }
    }
    private GroundScore terrainNet;
    private record GroundPoint(BlockPos pos,double cost) {}
    private BlockPos chooseGround(Minecraft m,Navigator.Terrain grid,List<GroundPoint> candidates,BlockPos original){
        if(candidates.size()<2||original==null)return original;
        candidates.sort(Comparator.comparingDouble(GroundPoint::cost));
        double bestCost=Double.MAX_VALUE,firstScore=0,chosenScore=0;
        BlockPos selected=original;
        var top=new ArrayList<Object>();
        int scored=0;
        for(var candidate:candidates){
            if(scored>=64||candidate.cost()>candidates.getFirst().cost()+240)break;
            var q=candidate.pos();
            double prob=terrainNet.score(m,grid,q);
            double adjusted=candidate.cost()-320*prob;
            if(scored++==0)firstScore=prob;
            if(adjusted<bestCost){selected=q;chosenScore=prob;bestCost=adjusted;}
            if(top.size()<5)top.add(Map.of("q",q.toShortString(),"cost",candidate.cost(),"p",prob));
        }
        j.recorder.write(m,j,"terrain_choice",Map.of("count",scored,"baseline",original.toShortString(),
            "selected",selected.toShortString(),"pBefore",firstScore,"pAfter",chosenScore,
            "changed",!original.equals(selected),"top",top,"weights",System.getProperty("pilot.terrainSha")));
        return selected;
    }
    private void roam(Minecraft m,boolean tree){
        var here=m.player.blockPosition();
        if(trialRoutes(m)){
            var edge=Navigator.supportedEdge(m);
            if(edge!=null){
                j.recorder.write(m,j,"edge_recovery",Map.of("from",here.toShortString(),"reason","standing_over_adjacent_support"));
                start(m,"回到脚下已有支撑的安全方块中心",edge);return;
            }
        }
        // Several consecutive safe steps share one direction; only then rotate to a new sector.
        double angle=((RunRecorder.progression(m)?j.heading+(progressionRoams++/3):j.heading++)*2.3999632297)%6.2831853;
        BlockPos aim=here.offset((int)(Math.cos(angle)*23),0,(int)(Math.sin(angle)*23));
        boolean seekTree=trialRoutes(m)&&Workshop.usable(m,"log")==0&&Workshop.usable(m,"planks")<9
            &&count(m,"stone_pickaxe")==0&&count(m,"iron_pickaxe")==0;
        boolean scoreGround=trialField(m)&&Boolean.getBoolean("pilot.canopyTrial")&&Boolean.getBoolean("pilot.terrainScore")
            &&Workshop.usable(m,"log")*4+Workshop.usable(m,"planks")<9&&count(m,"wooden_pickaxe")==0
            &&count(m,"stone_pickaxe")==0&&count(m,"iron_pickaxe")==0;
        if(scoreGround&&terrainNet==null)terrainNet=GroundScore.load(m);
        var farCandidates=new ArrayList<GroundPoint>();var nearCandidates=new ArrayList<GroundPoint>();
        if(tree||seekTree){
            var log=GateRoute.nearest(m,b->b.is(net.minecraft.tags.BlockTags.LOGS),4,Set.of());
            if(log!=null&&log.distSqr(here)>16*16&&log.distSqr(here)<80*80&&(!seekTree||recent.stream().noneMatch(last->last.distSqr(log)<144)))aim=log;
        }
        var grid=new Navigator.Terrain(m.level);
        var todo=new ArrayDeque<BlockPos>();var seen=new HashSet<BlockPos>();
        todo.add(here);seen.add(here);
        BlockPos best=null,nearBest=null;double score=Double.MAX_VALUE,nearScore=Double.MAX_VALUE;
        boolean naturalProgression=RunRecorder.progression(m);
        boolean aboveLeaves=trialRoutes(m)&&m.level.getBlockState(here.below()).is(net.minecraft.tags.BlockTags.LEAVES);
        while(!todo.isEmpty()&&seen.size()<1200){
            var q=todo.remove();
            if(q.distSqr(here)>49){
                double cost=q.distSqr(aim);
                for(var last:recent)if(q.distSqr(last)<144)cost+=500;
                if(trialRoutes(m)){
                    if(aboveLeaves&&!m.level.getBlockState(q.below()).is(net.minecraft.tags.BlockTags.LEAVES))cost-=380;
                    if(aboveLeaves)cost+=16*(q.getY()-here.getY());
                    if(recent.stream().anyMatch(last->q.distSqr(last)<9))cost+=5000;
                }
                if(scoreGround&&cost<5000&&grid.stand(q))farCandidates.add(new GroundPoint(q,cost));
                if(cost<score&&(!trialRoutes(m)||cost<5000)){score=cost;best=q;}
            }
            if(naturalProgression&&q.distSqr(here)>=4&&q.distSqr(here)<=49&&grid.stand(q)
                    &&recent.stream().noneMatch(last->q.distSqr(last)<(trialRoutes(m)?9:4))){
                double cost=q.distSqr(aim)+4*Math.max(0,q.getY()-here.getY());
                if(aboveLeaves){
                    cost+=32*(q.getY()-here.getY());
                    if(!m.level.getBlockState(q.below()).is(net.minecraft.tags.BlockTags.LEAVES))cost-=350;
                }
                if(scoreGround)nearCandidates.add(new GroundPoint(q,cost));
                if(cost<nearScore){nearScore=cost;nearBest=q;}
            }
            for(var d:net.minecraft.core.Direction.Plane.HORIZONTAL){
                var n=q.relative(d);
                if(!grid.stand(n))n=grid.stand(n.above())?n.above():n.below();
                if(!seen.contains(n)&&grid.stand(n)&&grid.transition(q,n)){todo.add(n);seen.add(n);}
            }
        }
        if(trialRoutes(m)){
            if(nearBest!=null&&aboveLeaves&&nearScore<score){best=null;}
            if(scoreGround){
                if(best!=null)best=chooseGround(m,grid,farCandidates,best);
                else if(nearBest!=null)nearBest=chooseGround(m,grid,nearCandidates,nearBest);
            }
            j.recorder.write(m,j,"route_scan",Map.of("visited",seen.size(),"onLeaves",aboveLeaves,"seekTree",seekTree,
                "aim",aim.toShortString(),"target",best!=null?best.toShortString():nearBest!=null?nearBest.toShortString():"none",
                "safeOrigin",grid.stand(here),"recent",recent.size()));
        }
        if(best==null&&naturalProgression){
            if(nearBest==null)throw new IllegalStateException("自然探索：无已验证可达的新落脚点；不挖未知出口");
            recent.addLast(here);if(recent.size()>12)recent.removeFirst();
            start(m,"走向已确认的附近安全边缘",new Navigator(nearBest,.5));return;
        }
        if(best==null){
            double nearest=Double.MAX_VALUE;
            for(var q:BlockPos.withinManhattan(here,8,5,8)){
                if(q.distSqr(here)<16||!grid.stand(q)||q.getY()<here.getY()||!m.level.canSeeSky(q))continue;
                double cost=q.distSqr(here)+q.distSqr(aim)*.1;
                if(cost<nearest){nearest=cost;best=q.immutable();}
            }
            if(best!=null){start(m,"挖通地面出口",new Quarry(best,1));return;}
            throw new IllegalStateException("周围没有可步行探索的陆地");
        }
        recent.addLast(here);if(recent.size()>12)recent.removeFirst();
        start(m,tree?"探索林地":"寻找新的资源点",new Navigator(best,1.5));
    }
    // Never throw out tools, food or valuable materials. Only excess natural blocks from this empty-start run.
    private boolean makeSpace(Minecraft m){
        var p=m.player;var inv=p.getInventory();var menu=p.inventoryMenu;
        if(!j.emptyStart||p.containerMenu!=menu||!menu.getCarried().isEmpty())return false;
        int free=0;
        for(int i=0;i<36;i++)if(inv.getItem(i).isEmpty())free++;
        if(free>=3)return false;
        for(var slot:menu.slots){
            if(slot.container!=inv||slot.getContainerSlot()>=36||slot.getContainerSlot()==inv.getSelectedSlot())continue;
            var stack=slot.getItem();
            if(stack.isEmpty()||stack.getCustomName()!=null||stack.isEnchanted())continue;
            String name=SurvivalHands.item(stack);
            boolean waste=Set.of("dirt","granite","andesite","diorite","tuff","calcite","netherrack","gravel").contains(name);
            boolean excess=(name.equals("cobblestone")||name.equals("cobbled_deepslate"))&&count(m,"stone_material")-stack.getCount()>=128;
            if(!waste&&!excess)continue;
            if(name.equals("gravel")&&count(m,"flint")<24)continue;
            m.gameMode.handleContainerInput(menu.containerId,slot.index,1,ContainerInput.THROW,p);
            j.event(m,"腾出空间，丢下普通 "+name);
            return true;
        }
        return false;
    }
    private boolean missing(Minecraft m,String... ids){
        for(var id:ids)if(count(m,id)>0)return false;
        return true;
    }
    private void craft(Minecraft m,String id,int amount){start(m,"制作 "+id,new Workshop(id,amount));}
    private void mine(Minecraft m,String id,int amount){start(m,"开采 "+id,new Quarry(id,amount));}
    private void hunt(Minecraft m,String id,int amount){start(m,"收集 "+id,new Combat(id,amount));}
    private void cook(Minecraft m,String raw,String result,int amount){
        if(!Smelter.nearby(m)&&count(m,"furnace")==0){
            if(count(m,"stone_material")<8)mine(m,"stone_material",8);else craft(m,"furnace",1);
            return;
        }
        int fuelNeed=amount-count(m,result)-count(m,"fuel")*8;
        if(fuelNeed>0&&count(m,"planks")<fuelNeed){
            if(count(m,"log")*4+count(m,"planks")<fuelNeed)start(m,"收集燃料",new Gather((fuelNeed+3)/4+2).whole());
            else craft(m,"planks",fuelNeed);
            return;
        }
        start(m,"熔炼 "+result,new Smelter(raw,result,amount));
    }
    private void lighting(Minecraft m){
        int torches=Workshop.usable(m,"torch"),fuel=Workshop.usable(m,"fuel");
        int logs=Workshop.usable(m,"log"),boards=Workshop.usable(m,"planks");
        if(fuel>0){
            int batches=Math.min(fuel,(RunGuide.STOCK-torches+3)/4);
            if(Workshop.usable(m,"stick")<batches && boards+logs*4<2){
                start(m,"为火把采木",new Gather(count(m,"log")+2,true).whole());return;
            }
            craft(m,"torch",count(m,"torch")+batches*4);return;
        }
        // Only pursue nearby exposed coal. A failed attempt falls back to charcoal.
        if(j.ticks>=coalRetry){
            coalRetry=j.ticks+2400;
            for(var q:BlockPos.withinManhattan(m.player.blockPosition(),4,3,4)){
                var state=m.level.getBlockState(q);
                if((state.is(Blocks.COAL_ORE)||state.is(Blocks.DEEPSLATE_COAL_ORE))
                    && SurvivalHands.trace(m,q,false)!=null && !q.equals(m.player.blockPosition().below())){
                    start(m,"采集就近的煤矿",Quarry.supplyCoal());return;
                }
            }
        }
        if(!Smelter.nearby(m)&&count(m,"furnace")==0){
            if(count(m,"stone_material")<8)mine(m,"stone_material",8);
            else if(!Workshop.nearTable(m)&&count(m,"crafting_table")==0&&boards+logs*4<4)
                start(m,"采木制作工作台",new Gather(count(m,"log")+2,true).whole());
            else craft(m,"furnace",1);
            return;
        }
        int batch=RunGuide.charcoalBatch(torches);
        // Reserve actual logs before converting other wood into fuel and sticks.
        int needBoards=batch+(Workshop.usable(m,"stick")>=batch-1?0:2);
        int required=batch+(Math.max(0,needBoards-boards)+3)/4;
        if(logs<required){start(m,"准备烧炭原木",new Gather(count(m,"log")+required-logs,true).whole());return;}
        if(boards<needBoards){craft(m,"planks",count(m,"planks")+needBoards-boards);return;}
        start(m,"木板作燃料烧制木炭",new Smelter("log","charcoal",count(m,"charcoal")+batch));
    }
    private boolean meal(Minecraft m,int stock){
        for(String id:List.of("beef","mutton","porkchop","chicken","rabbit","cod","salmon")){
            if(count(m,id)>0){
                cook(m,id,"cooked_"+id,count(m,"cooked_"+id)+count(m,id));return true;
            }
        }
        if(Combat.foodCount(m)>=stock)return false;
        hunt(m,"food",stock);return true;
    }
    private void choose(Minecraft m){
        if(j.death!=null && j.dimension.equals(j.deathWorld) && leg++<10){recover(m);return;}
        chooseProgress(m);
    }
    private void recover(Minecraft m){
            var p=m.player;
            var dest=j.death.pos();double d=Math.sqrt(p.blockPosition().distSqr(dest));
            if(d>70){
                var direction=dest.subtract(p.blockPosition());
                start(m,"返回死亡地点",new Navigator(p.blockPosition().offset((int)(direction.getX()*48/d),0,(int)(direction.getZ()*48/d)),6));return;
            }
            start(m,"回收物资",new Recover(dest));
    }
    private void chooseProgress(Minecraft m){
        var p=m.player;
        if(suspended!=null){var gate=suspended;suspended=null;start(m,resumePhase,gate);return;}
        if(m.level.dimension()==Level.END){
            if(j.dragon&&GateRoute.nearExit(m)!=null){
                j.exitStarted=true;start(m,"穿过末地返回门",new GateRoute("exit"));
            }else start(m,"末地决战",new EndFight());
            return;
        }
        int eyes=count(m,"ender_eye"),powder=count(m,"blaze_powder"),rods=count(m,"blaze_rod");
        int targetRods=rodsRequired(eyes,powder);
        if(m.level.dimension()==Level.NETHER){
            if(rods>=targetRods){
                start(m,"返回主世界",new GateRoute("home",j.netherEntry==null?null:j.netherEntry.pos()));
            }else if(!fortress)start(m,"寻找下界要塞",new GateRoute("fortress"));
            else hunt(m,"blaze_rod",targetRods);
            return;
        }
        if(m.level.dimension()!=Level.OVERWORLD)throw new IllegalStateException("无法识别这个维度");
        var back=Quarry.pendingReturn(m);
        if(back!=null){start(m,"沿矿道返回",back);return;}
        var pending=Smelter.pendingRecovery(m);
        if(pending!=null){start(m,"取回上次熔炼的物资",pending);return;}
        if((j.stronghold && (eyes>=13 || eyes>0&&GateRoute.nearFrames(m))) ||
                (GateRoute.nearExit(m)!=null&&count(m,"bow")>0)){
            start(m,"定位末地要塞",new GateRoute("stronghold"));return;
        }
        boolean weak=missing(m,"iron_pickaxe","diamond_pickaxe","netherite_pickaxe");
        boolean noStone=weak&&count(m,"stone_pickaxe")==0;
        int logs=count(m,"log"),boards=count(m,"planks");
        if(noStone&&count(m,"wooden_pickaxe")==0&&count(m,"stone_material")<3){
            if(logs*4+boards<9&&!Workshop.nearTable(m)){start(m,"空手采木",new Gather(3,true).whole());return;}
            craft(m,"wooden_pickaxe",1);return;
        }
        if(noStone){
            if(count(m,"stone_material")<3)mine(m,"stone_material",3);
            else craft(m,"stone_pickaxe",1);
            return;
        }
        if(missing(m,"stone_sword","iron_sword","diamond_sword","netherite_sword")){
            if(count(m,"stone_material")<2)mine(m,"stone_material",2);else craft(m,"stone_sword",1);
            return;
        }
        if(p.getFoodData().getFoodLevel()<=13&&Combat.foodCount(m)==0){hunt(m,"food",3);return;}
        if(Workshop.usable(m,"torch")<RunGuide.LOW){lighting(m);return;}
        if(logs*4+boards<12){
            if(Gather.bestAxe(m)<0&&count(m,"stone_axe")==0&&Workshop.usable(m,"stone_material")>=3
               &&Workshop.shortage(m,"stone_axe",1).isEmpty()){craft(m,"stone_axe",1);return;}
            start(m,"储备木材",new Gather(5,true).whole());return;}
        if(Smelter.nearby(m) && RunAdvisor.rawFood(m) && meal(m,0))return;
        if(weak&&count(m,"stone_pickaxe")<2){
            if(count(m,"stone_material")<3)mine(m,"stone_material",3);
            else craft(m,"stone_pickaxe",2);
            return;
        }
        boolean sword=missing(m,"iron_sword","diamond_sword","netherite_sword");
        boolean needPortal=rods<targetRods&&GateRoute.nearNetherGate(m)==null;
        boolean lighter=needPortal&&count(m,"flint_and_steel")==0;
        boolean bucket=missing(m,"bucket","water_bucket");
        int iron=(weak?3:0)+(sword?2:0)+(lighter?1:0)+(bucket?3:0);
        for(var a:SUIT)if(p.getItemBySlot(a.slot).isEmpty()){
            if(count(m,a.id)>0){start(m,"穿戴 "+a.id,new Wear(a));return;}
            iron+=a.iron;
        }
        if(iron>count(m,"iron_ingot")){
            // Put the first batches to use before committing to a long mining trip.
            int goal=weak?3:sword?2:iron;
            if(!weak&&!sword)for(var a:SUIT)if(p.getItemBySlot(a.slot).isEmpty()){goal=a.iron;break;}
            if(count(m,"iron_ingot")<goal){
                int raw=goal-count(m,"iron_ingot");
                if(count(m,"raw_iron")<raw)mine(m,"raw_iron",raw);
                else cook(m,"raw_iron","iron_ingot",goal);
                return;
            }
        }
        if(weak){craft(m,"iron_pickaxe",1);return;}
        if(sword){craft(m,"iron_sword",1);return;}
        for(var a:SUIT)if(p.getItemBySlot(a.slot).isEmpty()){craft(m,a.id,1);return;}
        if(meal(m,rods<targetRods?12:24))return;
        if(needPortal){
            if(lighter){
                if(count(m,"flint")==0)mine(m,"flint",1);else craft(m,"flint_and_steel",1);
                return;
            }
            if(count(m,"obsidian")<10){
                if(missing(m,"diamond_pickaxe","netherite_pickaxe")){
                    if(count(m,"stone_pickaxe")<3&&count(m,"diamond")<3){
                        if(count(m,"stone_material")<9)mine(m,"stone_material",9);else craft(m,"stone_pickaxe",3);
                    }else if(count(m,"diamond")<3)mine(m,"diamond",3);
                    else craft(m,"diamond_pickaxe",1);
                }else if(bucket)craft(m,"bucket",1);
                else mine(m,"obsidian",10);
                return;
            }
        }
        if(count(m,"bow")==0){
            if(count(m,"string")<3)hunt(m,"string",3);else craft(m,"bow",1);
            return;
        }
        int arrows=rods<targetRods?32:96;
        if(count(m,"arrow")<arrows){
            int batches=(arrows-count(m,"arrow")+3)/4;
            if(count(m,"feather")<batches)hunt(m,j.heading%3==2?"arrow":"feather",j.heading%3==2?arrows:batches);
            else if(count(m,"flint")<batches)mine(m,"flint",batches);
            else craft(m,"arrow",arrows);
            return;
        }
        if(count(m,"stone_material")<96){mine(m,"stone_material",96);return;}
        if(rods<targetRods){
            j.portal=new Journey.Point(p.blockPosition());start(m,"进入下界",new GateRoute("nether"));return;
        }
        if(bucket){craft(m,"bucket",1);return;}
        if(count(m,"water_bucket")==0){start(m,"准备落地用水",new PoolCaster());return;}
        if(eyes<EYES){
            if(count(m,"ender_pearl")<EYES-eyes)hunt(m,"ender_pearl",EYES-eyes);
            else craft(m,"ender_eye",EYES);
            return;
        }
        start(m,"定位末地要塞",new GateRoute("stronghold"));
    }
    static int rodsRequired(int eyes,int powder){return Math.max(0,(EYES-eyes-powder+1)/2);}

    private static final class Wear implements RunStep {
        final Armor armor;int wait;
        Wear(Armor a){armor=a;}
        public String status(){return "检查装备栏";}
        public boolean tick(Minecraft m){
            var p=m.player;var menu=p.inventoryMenu;
            if(!p.getItemBySlot(armor.slot).isEmpty())return true;
            if(menu!=p.containerMenu||!menu.getCarried().isEmpty())throw new IllegalStateException("请先关闭容器");
            if(++wait>30)throw new IllegalStateException("装备未生效");
            if(wait==1)for(var slot:menu.slots)if(slot.container==p.getInventory()&&slot.getContainerSlot()<36
                    &&SurvivalHands.item(slot.getItem()).equals(armor.id)){
                m.gameMode.handleContainerInput(menu.containerId,slot.index,0,ContainerInput.QUICK_MOVE,p);break;
            }
            return false;
        }
    }
    private static final class Recover implements RunStep {
        Navigator nav;DropPickup pickup;int ticks;final BlockPos where;
        final Set<Integer> missed=new HashSet<>();
        Recover(BlockPos q){where=q;nav=new Navigator(q,2.5);}
        public String status(){return pickup==null?"寻找死亡地点的掉落物":pickup.status();}
        public void cancel(Minecraft m){if(nav!=null)nav.cancel(m);if(pickup!=null)pickup.cancel(m);}
        public boolean tick(Minecraft m){
            if(++ticks>2400)throw new IllegalStateException("回收超时");
            if(nav!=null){if(!nav.tick(m))return false;nav=null;}
            if(pickup!=null){
                try{if(!pickup.tick(m))return false;}
                catch(IllegalStateException ex){pickup.cancel(m);missed.add(pickup.item.getId());}
                pickup=null;return false;
            }
            var drops=m.level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                new net.minecraft.world.phys.AABB(where).inflate(7),e->e.isAlive()&&!missed.contains(e.getId())&&m.player.hasLineOfSight(e));
            if(Combat.threat(m))throw new IllegalStateException("死亡点附近有威胁");
            var best=drops.stream().filter(e->DropPickup.fits(m,e)&&!e.isInLava()&&!e.isInWater()).min(Comparator.comparingDouble(e->{
                var s=e.getItem();var id=SurvivalHands.item(s);
                return m.player.distanceToSqr(e)-(s.isEnchanted()||id.contains("diamond")||id.contains("netherite")?500:s.isDamageableItem()?200:0);
            })).orElse(null);
            if(best==null)return true;
            pickup=new DropPickup(best);return false;
        }
    }
}
