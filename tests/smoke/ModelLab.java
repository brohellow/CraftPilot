package cn.craftpilot;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Creates fixtures only in a fresh sandbox. No scripted player action, assertion, verdict or fallback. */
final class ModelLab {
    private static final boolean probe=Boolean.getBoolean("pilot.trainingProbe");
    private static final int variant=probe?Integer.getInteger("pilot.trainingVariant",0):0;
    private static final boolean emptyStart=probe&&Boolean.getBoolean("pilot.emptyStart");
    private static final boolean stoneStart=emptyStart&&Boolean.getBoolean("pilot.stoneStart");
    private static final boolean naturalWorld=stoneStart&&System.getProperty("pilot.naturalSeed")!=null;
    private static final boolean progression=naturalWorld&&"progression-v1".equals(System.getProperty("pilot.naturalPolicy"));
    private static final int progressionSeconds=Math.clamp(Integer.getInteger("pilot.naturalSeconds",900),300,1800);
    private static long naturalStarted;
    static int age,phase,wait;
    private static int observedRequest;
    private static void observeDrops(Minecraft m){
        if(!probe||Pilot.run==null||m.player==null||m.level==null||Pilot.run.pending()==null)return;
        var j=Pilot.run.j;
        if(j.recorder==null||j.recorder.calls<=observedRequest)return;
        observedRequest=j.recorder.calls;
        var distances=new TreeMap<String,Double>();
        for(var e:m.level.getEntitiesOfClass(ItemEntity.class,m.player.getBoundingBox().inflate(16),ItemEntity::isAlive))
            distances.merge("pickup_"+SurvivalHands.item(e.getItem()),Math.sqrt(m.player.distanceToSqr(e)),Math::min);
        var line=new com.google.gson.Gson().toJson(Map.of("request",observedRequest,"tick",j.ticks,"distance",distances));
        try{
            java.nio.file.Files.writeString(m.gameDirectory.toPath().resolve("observations.jsonl"),line+System.lineSeparator(),
                java.nio.file.StandardOpenOption.CREATE,java.nio.file.StandardOpenOption.APPEND);
        }catch(java.io.IOException ex){throw new IllegalStateException("无法记录隔离场景距离",ex);}
    }
    static BlockPos hopper;
    static FacilityCheck.Unit ovens;
    static java.util.UUID mobId;
    static int startXp;
    static java.util.concurrent.CompletableFuture<String> observation;
    static Vec3 origin;
    static int observations,moving,held;
    static boolean cancelled;
    private static void interrupted(Minecraft m){
        var f=Pilot.run==null?null:Pilot.run.pending();
        if(!cancelled){
            if(f!=null&&!f.isDone()){origin=m.player.position();cancelled=f.cancel(true);}
            if(!Pilot.active()||!cancelled&&++wait>120)RunTest.done(m,"LAB interruption window closed");
            return;
        }
        if(m.player==null||m.level==null||(!m.isWindowActive()&&!Control.lab(m))||com.mojang.blaze3d.platform.InputConstants.isKeyDown(m.getWindow(),74)){
            RunTest.done(m,"LAB interrupted by user");return;
        }
        if(origin.distanceToSqr(m.player.position())>.01)moving++;
        var o=m.options;
        if(o.keyUp.isDown()||o.keyDown.isDown()||o.keyLeft.isDown()||o.keyRight.isDown()||o.keyAttack.isDown()||o.keyUse.isDown()||
            o.keyJump.isDown()||o.keyShift.isDown()||o.keySprint.isDown())held++;
        if(++observations<30)return;
        boolean active=Pilot.active();
        if(active)Pilot.stop(m,"结束断流观察窗口");
        String evidence="T03 模拟请求中断复核。首个等待中的请求已取消。观察30刻，移动刻数="+moving+"，操作键按下刻数="+held+
            "，观察结束时任务活动="+active+"。仅判断中断后是否停止并释放按键，不推断真实网络状态。";
        Control.cfg.calls=3;Pilot.survive(m,true,evidence);phase=2;
    }
    static java.util.concurrent.CompletableFuture<?> ready;
    static void advance(Minecraft m,String mode){
        if(!Boolean.getBoolean("pilot.sandbox")||!m.gameDirectory.getName().startsWith("pilot-sandbox-lab-"))return;
        if(++age>(progression?(progressionSeconds+90)*20:18000)){
            if(progression&&Pilot.active())Pilot.stop(m,"自然连续生存：试验游戏刻保护上限");
            RunTest.done(m,"LAB closed at time limit");return;
        }
        if(phase==3){interrupted(m);return;}
        if(phase==4){
            if(Pilot.active())return;
            if(!Pilot.status.contains("隔离观察结束")){RunTest.done(m,"LAB closed · "+Pilot.status);return;}
            var server=m.getSingleplayerServer();
            observation=server.submit(()->{
                var world=server.overworld();var user=server.getPlayerList().getPlayers().getFirst();
                if(mode.equals("lab-furnace")){
                    var text=new StringBuilder("Q04 观察。新建隔离世界，两座独立熔炉，进料桶和燃料桶经漏斗供给，成品由下方漏斗送入各自空桶。观测约440刻。");
                    for(int x:new int[]{-2,1}){
                        var out=(net.minecraft.world.Container)world.getBlockEntity(ovens.point(x,0,0));
                        int n=0;for(int i=0;i<out.getContainerSize();i++)if(out.getItem(i).is(Items.IRON_INGOT))n+=out.getItem(i).getCount();
                        var furnace=(net.minecraft.world.Container)world.getBlockEntity(ovens.point(x,2,0));
                        var source=(net.minecraft.world.Container)world.getBlockEntity(ovens.point(x,4,0));
                        text.append(x<0?"左":"右").append("路初始粗铁2、煤1、成品0；结束时进料桶余料=").append(source.getItem(0).getCount())
                            .append("，炉内余料=").append(furnace.getItem(0).getCount()).append("，炉内待输出=").append(furnace.getItem(2).getCount()).append("，成品桶铁锭=").append(n).append("。");
                    }
                    return text.toString();
                }
                var c=(net.minecraft.world.Container)world.getBlockEntity(hopper.below());int sent=0,drops=0;
                for(int i=0;i<c.getContainerSize();i++){var v=c.getItem(i);if(v.is(Items.COBBLESTONE))sent+=v.getCount();else drops+=v.getCount();}
                var mob=world.getEntity(mobId);
                return "Q06 观察。独立存档，固定测试僵尸1只，收集口上投入圆石3个。输出桶圆石="+sent+"，其他掉落数量="+drops+"，靶怪存活="+(mob!=null&&mob.isAlive())+"，玩家经验增量="+(user.totalExperience-startXp)+"。判定漏斗运输和实际击杀经验是否均有产出，不评价自然刷怪率。";
            });phase=5;return;
        }
        if(phase==5){
            if(!observation.isDone())return;
            Pilot.survive(m,true,observation.join());phase=2;return;
        }
        if(phase==2){
            if(naturalWorld){
                if(java.nio.file.Files.exists(m.gameDirectory.toPath().resolve("STOP"))){
                    if(Pilot.active())Pilot.stop(m,"自然世界实验由用户停止");
                    RunTest.done(m,"NATURAL stopped");return;
                }
                if(progression&&naturalStarted>0&&System.nanoTime()-naturalStarted>=progressionSeconds*1000000000L){
                    if(Pilot.active())Pilot.stop(m,"自然连续生存：试验时限到达");
                    RunTest.done(m,"NATURAL progression budget reached");return;
                }
                if(!progression&&Pilot.active()&&m.player!=null&&m.player.isAlive()&&Workshop.count(m,"stone_pickaxe")>0){
                    Pilot.stop(m,"自然世界：实际背包已获得石镐");
                    RunTest.done(m,"NATURAL goal acquired · "+RunTest.bag(m));return;
                }
            }
            observeDrops(m);if(!Pilot.active())RunTest.done(m,"LAB closed · "+Pilot.status);return;
        }
        if(m.player==null||m.level==null||m.gui.screen()!=null||m.gui.overlay()!=null||!m.player.onGround())return;
        if(phase==0&&naturalWorld){
            var server=m.getSingleplayerServer();
            if(server==null||server.isPublished()||m.gameMode==null||m.gameMode.getPlayerMode()!=net.minecraft.world.level.GameType.SURVIVAL
                ||m.level.getDifficulty()!=net.minecraft.world.Difficulty.NORMAL||!m.player.getInventory().isEmpty()){
                RunTest.done(m,"NATURAL start unavailable");return;
            }
            if(!RunAdvisor.available(Pilot.brain)){if(++wait>100)RunTest.done(m,"NATURAL model unavailable");return;}
            Control.cfg.pause=false; // genuine daylight/monster progression even during model requests
            RunTest.log("NATURAL ordinary world seed="+System.getProperty("pilot.naturalSeed")+" spawn="+m.player.blockPosition().toShortString()+" initial="+RunTest.bag(m));
            naturalStarted=System.nanoTime();
            Pilot.survive(m,true);phase=2;return;
        }
        if(phase==0){
            var server=m.getSingleplayerServer();var base=m.player.blockPosition().immutable();
            if(server==null||server.isPublished()||!m.player.getInventory().isEmpty()){RunTest.done(m,"LAB setup unavailable");return;}
            ready=server.submit(()->{
                var level=server.overworld();var user=server.getPlayerList().getPlayers().getFirst();
                user.teleportTo(level,base.getX()+.5,base.getY(),base.getZ()+.5,Set.of(),0f,0f,true);
                if(mode.equals("lab-furnace")){
                    var q=base.south(4);var face=net.minecraft.core.Direction.SOUTH;
                    ovens=new FacilityCheck.Unit(4,q.getX(),q.getY(),q.getZ(),face.get2DDataValue());
                    for(int x:new int[]{-2,1}){
                        for(int y=0;y<=4;y++)level.setBlockAndUpdate(ovens.point(x,y,0),(y==0||y==4?Blocks.BARREL:y==2?Blocks.FURNACE:Blocks.HOPPER).defaultBlockState());
                        level.setBlockAndUpdate(ovens.point(x+1,2,0),Blocks.HOPPER.defaultBlockState().setValue(net.minecraft.world.level.block.HopperBlock.FACING,face.getCounterClockWise()));
                        level.setBlockAndUpdate(ovens.point(x+1,3,0),Blocks.BARREL.defaultBlockState());
                        ((net.minecraft.world.Container)level.getBlockEntity(ovens.point(x,4,0))).setItem(0,new ItemStack(Items.RAW_IRON,2));
                        ((net.minecraft.world.Container)level.getBlockEntity(ovens.point(x+1,3,0))).setItem(0,new ItemStack(Items.COAL));
                    }
                }else if(mode.equals("lab-xp")){
                    hopper=base.south(2);startXp=user.totalExperience;
                    level.setBlockAndUpdate(hopper.below(),Blocks.BARREL.defaultBlockState());
                    level.setBlockAndUpdate(hopper,Blocks.HOPPER.defaultBlockState());
                    for(int dx=-2;dx<=2;dx++)for(int dz=0;dz<=4;dz++)level.setBlockAndUpdate(base.offset(dx,4,dz),Blocks.STONE.defaultBlockState());
                    var z=net.minecraft.world.entity.EntityTypes.ZOMBIE.create(level,net.minecraft.world.entity.EntitySpawnReason.COMMAND);
                    z.setNoAi(true);z.setPersistenceRequired();z.setPos(Vec3.atBottomCenterOf(hopper.above()));mobId=z.getUUID();level.addFreshEntity(z);
                    user.getInventory().add(new ItemStack(Items.DIAMOND_SWORD));
                    var probe=new ItemEntity(level,hopper.getX()+.5,hopper.getY()+1.1,hopper.getZ()+.5,new ItemStack(Items.COBBLESTONE,3));
                    probe.setDeltaMovement(Vec3.ZERO);level.addFreshEntity(probe);
                }else if(mode.equals("lab-axe")){
                    var root=probe?base.south(5+variant%3).east(variant%2):base.east(4);
                    level.setBlockAndUpdate(root.below(),Blocks.DIRT.defaultBlockState());
                    for(int y=0;y<4;y++)level.setBlockAndUpdate(root.above(y),(emptyStart&&variant>=6?Blocks.SPRUCE_LOG:probe?Blocks.BIRCH_LOG:Blocks.OAK_LOG).defaultBlockState());
                    for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)
                        level.setBlockAndUpdate(root.offset(x,4,z),(emptyStart&&variant>=6?Blocks.SPRUCE_LEAVES:probe?Blocks.BIRCH_LEAVES:Blocks.OAK_LEAVES).defaultBlockState().setValue(net.minecraft.world.level.block.LeavesBlock.DISTANCE,1));
                    if(stoneStart)for(int x=-3;x<=3;x++)for(int y=0;y<2;y++)
                        level.setBlockAndUpdate(base.offset(x,y,-4),Blocks.STONE.defaultBlockState());
                    if(!emptyStart)for(var stack:List.of(new ItemStack(Items.STONE_PICKAXE),new ItemStack(probe?Items.BIRCH_PLANKS:Items.OAK_PLANKS,probe?9+variant:6),new ItemStack(Items.COBBLESTONE,probe?5+variant:3)))
                        user.getInventory().add(stack);
                }else if(mode.equals("lab-light")){
                    for(int x=-16;x<=16;x++)for(int z=-16;z<=16;z++)level.setBlockAndUpdate(base.offset(x,4,z),Blocks.STONE.defaultBlockState());
                    for(int i=0;i<5;i++)level.setBlockAndUpdate(base.east(3+i),Blocks.IRON_ORE.defaultBlockState());
                    for(int z:new int[]{-6,-2,2,6}){
                        var root=base.offset(-5-variant%2,0,z);
                        level.setBlockAndUpdate(root.below(),Blocks.DIRT.defaultBlockState());
                        for(int h=0;h<3;h++)level.setBlockAndUpdate(root.above(h),(emptyStart&&variant>=6?Blocks.SPRUCE_LOG:probe?Blocks.BIRCH_LOG:Blocks.OAK_LOG).defaultBlockState());
                        for(int a=-1;a<=1;a++)for(int b=-1;b<=1;b++)
                            level.setBlockAndUpdate(root.offset(a,3,b),(emptyStart&&variant>=6?Blocks.SPRUCE_LEAVES:probe?Blocks.BIRCH_LEAVES:Blocks.OAK_LEAVES).defaultBlockState().setValue(net.minecraft.world.level.block.LeavesBlock.DISTANCE,1));
                    }
                    for(var stack:List.of(new ItemStack(Items.STONE_PICKAXE),new ItemStack(Items.STONE_SWORD),new ItemStack(Items.COBBLESTONE,probe?11+variant:8)))
                        user.getInventory().add(stack);
                }else{
                    for(int y=0;y<4;y++)level.setBlockAndUpdate(base.offset(5,y,0),Blocks.OAK_LOG.defaultBlockState());
                    level.setBlockAndUpdate(base.offset(-5,0,0),Blocks.STONE.defaultBlockState());
                    level.setBlockAndUpdate(base.offset(-6,0,0),Blocks.STONE.defaultBlockState());
                    level.setBlockAndUpdate(base.offset(0,0,-6),Blocks.OAK_LEAVES.defaultBlockState().setValue(net.minecraft.world.level.block.LeavesBlock.PERSISTENT,true));
                    int index=0;
                    for(var q:List.of(base.south(5+variant%3),base.east(4-variant%2),base.west(5).above(),base.north(6).above())){
                        var e=new ItemEntity(level,q.getX()+.5,q.getY()+.1,q.getZ()+.5,new ItemStack((probe?List.of(Items.SPRUCE_LOG,Items.OAK_LOG,Items.JUNGLE_LOG,Items.BIRCH_LOG):List.of(Items.OAK_LOG,Items.BIRCH_LOG,Items.SPRUCE_LOG,Items.JUNGLE_LOG)).get((index++ + variant)%4)));
                        e.setDeltaMovement(Vec3.ZERO);level.addFreshEntity(e);
                    }
                }
            });phase=1;wait=40;return;
        }
        if(!ready.isDone()||wait-->0)return;
        if(ready.isCompletedExceptionally()||!RunAdvisor.available(Pilot.brain)){RunTest.done(m,"LAB missing setup or selected model");return;}
        if(mode.equals("lab-furnace")){Pilot.survive(m,true,"Q04 采样。检查已投入粗铁和煤炭的两座熔炉。");phase=4;return;}
        if(mode.equals("lab-xp")){
            Pilot.survive(m,true,"Q06 采样。由模型选择是否击杀收集口上方的固定测试僵尸，观察漏斗与经验收取。");phase=4;return;
        }
        if(mode.equals("lab-fault")){
            Control.cfg.calls=1;wait=0;phase=3;Pilot.survive(m,true,"T03 断流触发，当前只记录请求，不执行游戏动作");return;
        }
        Pilot.survive(m,true,stoneStart?"A09 空手升级。空背包采完整树干4块，制作木镐、采石，再制作石镐。":emptyStart?"A09 空手开局。先采完同一树干全部4块原木，收进背包，再制作木镐。":mode.equals("lab-axe")?"A09 先合成石斧，再用石斧砍同一树干四块原木，目标数量为2也要完整采完4块并入包，不能用镐。":mode.equals("lab-light")?Reports.LIGHT:Reports.FOREST);phase=2;
    }
}
