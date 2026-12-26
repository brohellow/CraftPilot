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
    private long reconsider;
    private String selected;
    private RunStep step;
    private GateRoute suspended;
    private String resumePhase;
    private int cleanup;
    private CompletableFuture<Boolean> proof;
    private boolean fortress,respawning,winning,nearExit;
    private int delay,waiting,quiet,failed,leg,again;
    private String label="",lastFailure="";
    private final Deque<BlockPos> recent=new ArrayDeque<>();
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
    SurvivalRun(Minecraft m,boolean advise){
        advisor=advise&&RunAdvisor.local(Pilot.brain)?Pilot.brain:null;
        check(m);server=m.getSingleplayerServer();player=m.player.getUUID();
        j=Journey.load(m);
        if(j.finished)throw new IllegalStateException("这个存档已验证击龙并返回");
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
        try{release(m);}finally{j.event(m,why);}
    }
    private void start(Minecraft m,String phase,RunStep next){
        step=next;label=phase;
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
                suspended=null;release(m);respawning=true;j.deaths++;j.exitStarted=false;j.credits=false;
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
        if(j.ticks%200==0)j.save();
        verify(m);
        if(!j.baseline||proof!=null&&j.ticks<10)return null;
        String dim=m.level.dimension().identifier().toString();
        if(!dim.equals(j.dimension)){
            boolean leftEnd=j.dimension.equals("minecraft:the_end");
            suspended=null;release(m);fortress=false;recent.clear();
            j.dimension=dim;delay=30;
            if(m.level.dimension()==Level.NETHER)j.netherEntry=new Journey.Point(p.blockPosition());
            if(m.level.dimension()==Level.END){j.exitStarted=false;j.credits=false;}
            if(victory(j.dragon,leftEnd&&j.exitStarted&&(j.credits||nearExit),!p.isAlive(),m.level.dimension()==Level.OVERWORLD)){
                j.finished=true;j.phase="已通关";return "通关已验证 · 击败末影龙并经出口返回主世界";
            }
            j.event(m,"进入 "+dim);
        }
        if(j.exitStarted&&m.level.dimension()==Level.END && j.ticks%3==0){
            for(var q:BlockPos.withinManhattan(p.blockPosition(),2,2,2))
                if(m.level.getBlockState(q).is(Blocks.END_PORTAL)){nearExit=true;break;}
        }
        if(delay-->0)return null;
        try{
            if(!p.onGround()&&step==null&&!p.isInWater())return null;
            boolean crossing=step instanceof WaterCrossing || step instanceof GateRoute gate&&gate.swimming();
            if(!crossing&&p.isInWater()&&m.level.dimension()==Level.OVERWORLD&&!(step instanceof PoolCaster)){
                interrupt(m);start(m,"寻找安全上岸点",new WaterCrossing(p.blockPosition()));return null;
            }
            if(!crossing&&!(step instanceof Combat || step instanceof EndFight) && j.ticks%5==0 && !ownsScreen(m)){
                if(Combat.threat(m)){interrupt(m);start(m,"应对威胁",new Combat("defend",1));}
                else if((p.getFoodData().getFoodLevel()<=14||p.getHealth()<16)&&Combat.canEat(m)){
                    interrupt(m);start(m,"补充饱食度",new Combat("eat",1));
                }
            }
            if(--cleanup<=0 && (step==null||step instanceof Quarry&&!step.mining()) && p.onGround()&&m.gui.screen()==null){
                cleanup=20;
                if(makeSpace(m)){delay=4;return null;}
            }
            if(step==null){choose(m);return null;}
            if(j.ticks%20==0)Pilot.notice(m,label+" · "+step.status()+" · J 停止");
            if(!step.tick(m))return null;
            if(step instanceof EndFight&&!j.dragon){
                if(++quiet>600)return "已发现出口，未获得本次原版击龙进度";
                if(proof==null)proof=advancement();
                return null;
            }
            if(step instanceof RunAdvisor review){
                selected=review.decision();
                reconsider=j.ticks+(review.accepted()?600:2400);
                release(m);return null;
            }
            if(label.equals("寻找下界要塞"))fortress=true;
            if(label.equals("回收物资")){j.death=null;leg=0;}
            if(!(step instanceof Navigator)&&!label.equals("应对威胁")&&!label.equals("寻找下界要塞"))failed=0;
            release(m);delay=6;j.event(m,"已执行 "+label);
            return null;
        }catch(IllegalStateException ex){
            var old=step;
            String why=ex.getMessage()==null?"执行受阻":ex.getMessage();
            release(m);j.failures++;j.event(m,label+" · "+why);
            if(why.equals(lastFailure))again++;else again=0;
            lastFailure=why;
            if(++failed>36||again>14||why.contains("背包已满")||why.contains("请留出背包空间")||why.contains("鼠标"))
                return "挑战暂停 · "+why;
            if(label.equals("回收物资")||label.equals("返回死亡地点")){j.death=null;delay=10;return null;}
            if(m.level.dimension()==Level.NETHER){
                fortress=false;
                delay=old instanceof Combat?60:18;
            }else if(m.level.dimension()==Level.OVERWORLD && p.onGround()){
                if(why.contains("原木") && old instanceof Workshop)start(m,"补充木材",new Gather(count(m,"log")+4));
                else if(old instanceof Navigator || old instanceof Gather || old instanceof Combat ||
                        old instanceof Quarry || old instanceof PoolCaster || old instanceof GateRoute || why.contains("空地")||why.contains("放置")){
                    roam(m,old instanceof Gather);
                }else delay=20;
            }else delay=12;
            return null;
        }
    }

    private void roam(Minecraft m,boolean tree){
        var here=m.player.blockPosition();
        double angle=(j.heading++*2.3999632297)%6.2831853;
        BlockPos aim=here.offset((int)(Math.cos(angle)*23),0,(int)(Math.sin(angle)*23));
        if(tree){
            var log=GateRoute.nearest(m,b->b.is(net.minecraft.tags.BlockTags.LOGS),4,Set.of());
            if(log!=null&&log.distSqr(here)>16*16&&log.distSqr(here)<80*80)aim=log;
        }
        var grid=new Navigator.Terrain(m.level);
        var todo=new ArrayDeque<BlockPos>();var seen=new HashSet<BlockPos>();
        todo.add(here);seen.add(here);
        BlockPos best=null;double score=Double.MAX_VALUE;
        while(!todo.isEmpty()&&seen.size()<1200){
            var q=todo.remove();
            if(q.distSqr(here)>49){
                double cost=q.distSqr(aim);
                for(var last:recent)if(q.distSqr(last)<144)cost+=500;
                if(cost<score){score=cost;best=q;}
            }
            for(var d:net.minecraft.core.Direction.Plane.HORIZONTAL){
                var n=q.relative(d);
                if(!grid.stand(n))n=grid.stand(n.above())?n.above():n.below();
                if(!seen.contains(n)&&grid.stand(n)&&grid.transition(q,n)){todo.add(n);seen.add(n);}
            }
        }
        if(best==null){
            double nearest=Double.MAX_VALUE;
            for(var q:BlockPos.withinManhattan(here,8,5,8)){
                if(q.distSqr(here)<16||!grid.stand(q)||q.getY()<here.getY()||!m.level.canSeeSky(q))continue;
                double cost=q.distSqr(here)+q.distSqr(aim)*.1;
                if(cost<nearest){nearest=cost;best=q.immutable();}
            }
            if(best!=null){start(m,"挖通地面出口",new Quarry(best,1));return;}
            throw new IllegalStateException("周围没有可步行探索的陆地 · "+lastFailure);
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
            if(count(m,"log")*4+count(m,"planks")<fuelNeed)start(m,"收集燃料",new Gather((fuelNeed+3)/4+2));
            else craft(m,"planks",fuelNeed);
            return;
        }
        start(m,"熔炼 "+result,new Smelter(raw,result,amount));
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
        var p=m.player;
        if(j.death!=null && j.dimension.equals(j.deathWorld) && leg++<10){
            var dest=j.death.pos();double d=Math.sqrt(p.blockPosition().distSqr(dest));
            if(d>70){
                var direction=dest.subtract(p.blockPosition());
                start(m,"返回死亡地点",new Navigator(p.blockPosition().offset((int)(direction.getX()*48/d),0,(int)(direction.getZ()*48/d)),6));return;
            }
            start(m,"回收物资",new Recover(dest));return;
        }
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
            if(logs*4+boards<9&&!Workshop.nearTable(m)){start(m,"空手采木",new Gather(3));return;}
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
        if(advisor!=null&&j.ticks>=reconsider&&p.onGround()&&!Combat.threat(m)&&p.getHealth()>=12){
            if(RunAdvisor.choices(m,RunAdvisor.visible(m)).size()>1){
                start(m,"研判补给",new RunAdvisor(advisor,j));return;
            }
            reconsider=j.ticks+200;
        }
        if(selected!=null){
            String next=selected;selected=null;
            if(!next.equals(RunAdvisor.DEFAULT)&&RunAdvisor.choices(m,RunAdvisor.visible(m)).contains(next)){
                if(next.equals("wood"))start(m,"储备木材",new Gather(5));
                else hunt(m,next,1+(next.equals("food")?Combat.foodCount(m):count(m,next)));
                return;
            }
        }
        if(logs*4+boards<12){start(m,"储备木材",new Gather(5));return;}
        if(p.getFoodData().getFoodLevel()<=13&&Combat.foodCount(m)==0){hunt(m,"food",3);return;}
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
            int goal=weak?3:iron;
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
        Navigator nav;int ticks;final BlockPos where;
        Recover(BlockPos q){where=q;nav=new Navigator(q,2.5);}
        public String status(){return "寻找死亡地点的掉落物";}
        public void cancel(Minecraft m){if(nav!=null)nav.cancel(m);}
        public boolean tick(Minecraft m){
            if(++ticks>2400)throw new IllegalStateException("回收超时");
            if(nav!=null&&!nav.tick(m))return false;
            var drops=m.level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                new net.minecraft.world.phys.AABB(where).inflate(7),e->e.isAlive()&&m.player.hasLineOfSight(e));
            if(drops.isEmpty()||m.player.getInventory().getFreeSlot()<0)return true;
            nav=new Navigator(drops.getFirst().blockPosition(),0);return false;
        }
    }
}
