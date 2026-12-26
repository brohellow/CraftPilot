package cn.craftpilot;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.Blocks;

/** Test fixture only. A river across the entire local search area, with raised dry banks. */
final class WaterScenario {
    private static BlockPos origin;
    private static boolean seen;
    private static int wait;
    private static WaterCrossing test;
    static void advance(Minecraft m){
        if(!Boolean.getBoolean("pilot.sandbox")||!"water".equals(System.getProperty("pilot.run"))
            ||!m.gameDirectory.getAbsolutePath().contains("pilot-sandbox-")||!Sense.solo(m))
            throw new IllegalStateException("WaterScenario requires an isolated smoke world");
        if(m.gui.screen()!=null||m.gui.overlay()!=null||wait-->0)return;
        var p=m.player;
        if(origin==null){
            if(!p.onGround())return;
            if(m.gameMode.getPlayerMode()!=GameType.SURVIVAL||m.level.dimension()!=Level.OVERWORLD
                ||!p.getInventory().isEmpty())throw new IllegalStateException("expected empty overworld survival fixture");
            var s=m.getSingleplayerServer();
            origin=p.blockPosition().immutable();
            s.execute(()->{
                for(int x=-34;x<=34;x++)for(int z=5;z<=19;z++)for(int h=1;h<=3;h++)
                    s.overworld().setBlockAndUpdate(origin.offset(x,-h,z),Blocks.WATER.defaultBlockState());
            });
            RunTest.log("water fixture starts "+origin.toShortString());
            wait=30;return;
        }
        if(test==null){
            if(!WaterCrossing.ahead(m,origin.south(25)))throw new IllegalStateException("water not seen ahead");
            test=new WaterCrossing(origin.south(25));RunTest.exercise=test;
        }
        if(p.isInWater())seen=true;
        if(RunTest.ticks%30==0)RunTest.log("water position "+p.position()+" wet="+p.isInWater()+" "+test.status());
        if(test.tick(m)){
            if(!seen||p.getZ()<origin.getZ()+20||p.isInWater()||!p.onGround()||p.getAirSupply()<250)
                throw new IllegalStateException("not verified on dry opposite shore");
            RunTest.done(m,"PASS water reached far bank "+p.position()+" air "+p.getAirSupply());
        }
    }
}
