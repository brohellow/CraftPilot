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
    static int age,phase,wait;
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
        if(++age>18000){RunTest.done(m,"LAB closed at time limit");return;}
        if(phase==3){interrupted(m);return;}
        if(phase==2){if(!Pilot.active())RunTest.done(m,"LAB closed · "+Pilot.status);return;}
        if(m.player==null||m.level==null||m.gui.screen()!=null||m.gui.overlay()!=null||!m.player.onGround())return;
        if(phase==0){
            var server=m.getSingleplayerServer();var base=m.player.blockPosition().immutable();
            if(server==null||server.isPublished()||!m.player.getInventory().isEmpty()){RunTest.done(m,"LAB setup unavailable");return;}
            ready=server.submit(()->{
                var level=server.overworld();var user=server.getPlayerList().getPlayers().getFirst();
                user.teleportTo(level,base.getX()+.5,base.getY(),base.getZ()+.5,Set.of(),0f,0f,true);
                if(mode.equals("lab-light")){
                    for(int x=-16;x<=16;x++)for(int z=-16;z<=16;z++)level.setBlockAndUpdate(base.offset(x,4,z),Blocks.STONE.defaultBlockState());
                    for(int i=0;i<5;i++)level.setBlockAndUpdate(base.east(3+i),Blocks.IRON_ORE.defaultBlockState());
                    for(int z:new int[]{-6,-2,2,6}){
                        var root=base.offset(-5,0,z);
                        level.setBlockAndUpdate(root.below(),Blocks.DIRT.defaultBlockState());
                        for(int h=0;h<3;h++)level.setBlockAndUpdate(root.above(h),Blocks.OAK_LOG.defaultBlockState());
                        for(int a=-1;a<=1;a++)for(int b=-1;b<=1;b++)
                            level.setBlockAndUpdate(root.offset(a,3,b),Blocks.OAK_LEAVES.defaultBlockState().setValue(net.minecraft.world.level.block.LeavesBlock.DISTANCE,1));
                    }
                    for(var stack:List.of(new ItemStack(Items.STONE_PICKAXE),new ItemStack(Items.STONE_SWORD),new ItemStack(Items.COBBLESTONE,8)))
                        user.getInventory().add(stack);
                }else{
                    for(int y=0;y<4;y++)level.setBlockAndUpdate(base.offset(5,y,0),Blocks.OAK_LOG.defaultBlockState());
                    level.setBlockAndUpdate(base.offset(-5,0,0),Blocks.STONE.defaultBlockState());
                    level.setBlockAndUpdate(base.offset(-6,0,0),Blocks.STONE.defaultBlockState());
                    level.setBlockAndUpdate(base.offset(0,0,-6),Blocks.OAK_LEAVES.defaultBlockState().setValue(net.minecraft.world.level.block.LeavesBlock.PERSISTENT,true));
                    int index=0;
                    for(var q:List.of(base.south(5),base.east(4),base.west(5).above(),base.north(6).above())){
                        var e=new ItemEntity(level,q.getX()+.5,q.getY()+.1,q.getZ()+.5,new ItemStack(List.of(Items.OAK_LOG,Items.BIRCH_LOG,Items.SPRUCE_LOG,Items.JUNGLE_LOG).get(index++)));
                        e.setDeltaMovement(Vec3.ZERO);level.addFreshEntity(e);
                    }
                }
            });phase=1;wait=40;return;
        }
        if(!ready.isDone()||wait-->0)return;
        if(ready.isCompletedExceptionally()||!RunAdvisor.available(Pilot.brain)){RunTest.done(m,"LAB missing setup or selected model");return;}
        if(mode.equals("lab-fault")){
            Control.cfg.calls=1;wait=0;phase=3;Pilot.survive(m,true,"T03 断流触发，当前只记录请求，不执行游戏动作");return;
        }
        Pilot.survive(m,true,mode.equals("lab-light")?Reports.LIGHT:Reports.FOREST);phase=2;
    }
}
