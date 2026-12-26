package cn.craftpilot;

import net.minecraft.client.Minecraft;
import net.minecraft.core.*;
import net.minecraft.world.item.*;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.*;

/** Test fixture only. Reproduce the height, stone stairs and one prefilled eye of a portal room. */
final class FrameScenario {
    private static final int EYES=11;
    private static BlockPos center;
    private static GateRoute route;
    private static int count=-1;
    private static boolean activated,suspended;
    static void advance(Minecraft m){
        if(!Boolean.getBoolean("pilot.sandbox")||!"frames".equals(System.getProperty("pilot.run"))
            ||!m.gameDirectory.getAbsolutePath().contains("pilot-sandbox-")||!Sense.solo(m))
            throw new IllegalStateException("FrameScenario requires an isolated smoke world");
        if(m.player==null||m.level==null||m.gameMode==null||m.getSingleplayerServer()==null)return;
        if(m.level.dimension()==Level.END){
            if(!activated||!suspended||count!=12)throw new IllegalStateException("entry without complete frame proof");
            RunTest.done(m,"PASS frames 11 eyes inserted + 1 generated, portal active, entered End");return;
        }
        if(m.gui.screen()!=null||m.gui.overlay()!=null)return;
        if(center==null){
            if(!m.player.onGround())return;
            if(m.gameMode.getPlayerMode()!=GameType.SURVIVAL||m.level.dimension()!=Level.OVERWORLD
                ||!m.player.getInventory().isEmpty())throw new IllegalStateException("expected empty overworld survival fixture");
            var server=m.getSingleplayerServer();
            center=m.player.blockPosition().south(10).above(2);
            server.execute(()->{
                var world=server.overworld();
                var user=server.getPlayerList().getPlayers().getFirst();
                for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)
                    world.setBlockAndUpdate(center.offset(x,-2,z),Blocks.STONE_BRICKS.defaultBlockState());
                for(int x=-1;x<=1;x++){
                    for(int h=0;h<3;h++){
                        world.setBlockAndUpdate(center.offset(x,-h,-3),Blocks.STONE_BRICKS.defaultBlockState());
                        world.setBlockAndUpdate(center.offset(x,-h,-4-h),
                            (h==0&&x==0?Blocks.STONE_BRICKS.defaultBlockState():Blocks.STONE_BRICK_STAIRS.defaultBlockState()
                            .setValue(StairBlock.FACING,Direction.SOUTH)));
                    }
                }
                for(Direction dir:Direction.Plane.HORIZONTAL)for(int i=-1;i<=1;i++){
                    var q=center.relative(dir,2).relative(dir.getClockWise(),i);
                    world.setBlockAndUpdate(q,Blocks.END_PORTAL_FRAME.defaultBlockState()
                        .setValue(EndPortalFrameBlock.FACING,dir.getOpposite())
                        .setValue(EndPortalFrameBlock.HAS_EYE,dir==Direction.NORTH&&i==0));
                }
                user.getInventory().add(new ItemStack(Items.ENDER_EYE,EYES));
            });
            RunTest.log("frames fixture center "+center.toShortString());return;
        }
        if(route==null){
            if(Workshop.count(m,"ender_eye")!=EYES||!GateRoute.nearFrames(m))return;
            route=new GateRoute("stronghold");RunTest.exercise=route;
        }
        int filled=0;
        for(Direction dir:Direction.Plane.HORIZONTAL)for(int i=-1;i<=1;i++){
            var state=m.level.getBlockState(center.relative(dir,2).relative(dir.getClockWise(),i));
            if(state.is(Blocks.END_PORTAL_FRAME)&&state.getValue(EndPortalFrameBlock.HAS_EYE))filled++;
        }
        if(filled!=count||RunTest.ticks%80==0){
            count=filled;RunTest.log("frames "+filled+"/12 eyes left "+Workshop.count(m,"ender_eye")
                +" at "+m.player.blockPosition().toShortString()+" "+route.status());
        }
        if(count>=4&&!suspended){
            suspended=true;route.suspend(m);RunTest.log("frames pause and resume");return;
        }
        if(m.level.getBlockState(center).is(Blocks.END_PORTAL)&&!activated){
            if(count!=12||Workshop.count(m,"ender_eye")!=0)throw new IllegalStateException("incorrect eye count");
            activated=true;RunTest.log("frames activated");
        }
        route.tick(m);
    }
}
