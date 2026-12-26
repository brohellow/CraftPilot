package cn.craftpilot;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;

/** Only the isolated test mod supplies terrain and an empty bucket. No obsidian is seeded. */
final class PoolScenario {
    private static BlockPos start;
    private static PoolCaster action;
    private static boolean filled,placed;
    private static int stage,cooldown;
    private static int obsidian(Minecraft m) {
        int count=0;
        for(int x=7;x<=10;x++)for(int z=-2;z<=2;z++)
            if(m.level.getBlockState(start.offset(x,-1,z)).is(Blocks.OBSIDIAN))count++;
        return count;
    }
    static void advance(Minecraft m) {
        if(!Boolean.getBoolean("pilot.sandbox") || !"pool".equals(System.getProperty("pilot.run"))
            || !m.gameDirectory.getAbsolutePath().contains("pilot-sandbox-") || !Sense.solo(m))
            throw new IllegalStateException("PoolScenario requires an isolated smoke world");
        if(m.gui.screen()!=null || m.gui.overlay()!=null || cooldown-->0)return;
        if(stage==0) {
            if(!m.player.onGround())return;
            if(!m.player.getInventory().isEmpty() || m.gameMode.getPlayerMode()!=GameType.SURVIVAL
                || m.level.dimension()!=Level.OVERWORLD)throw new IllegalStateException("expected fresh survival fixture");
            start=m.player.blockPosition();
            var server=m.getSingleplayerServer();
            server.execute(()->{
                var world=server.overworld();
                for(int x=-6;x<=-4;x++)for(int z=-1;z<=1;z++)
                    world.setBlockAndUpdate(start.offset(x,-1,z),Blocks.WATER.defaultBlockState());
                for(int x=7;x<=10;x++)for(int z=-2;z<=2;z++) {
                    world.setBlockAndUpdate(start.offset(x,-2,z),Blocks.STONE.defaultBlockState());
                    world.setBlockAndUpdate(start.offset(x,-1,z),Blocks.LAVA.defaultBlockState());
                }
                world.setBlockAndUpdate(start.east(5),Blocks.STONE.defaultBlockState());
                server.getPlayerList().getPlayers().getFirst().getInventory().add(new ItemStack(Items.BUCKET));
            });
            RunTest.log("pool fixture at "+start.toShortString());
            stage=1;cooldown=25;return;
        }
        if(stage==1) {
            if(Workshop.count(m,"bucket")!=1 || obsidian(m)!=0)throw new IllegalStateException("invalid bucket fixture");
            action=new PoolCaster();RunTest.exercise=action;stage=2;
        }
        if(RunTest.ticks%30==0)RunTest.log("pool stage="+stage+" "+action.status()+" "+m.player.blockPosition().toShortString()
            +" obsidian="+obsidian(m)+" "+RunTest.bag(m));
        if(stage==3 && Workshop.count(m,"bucket")==1 && m.level.getBlockState(start.east(6)).is(Blocks.WATER))placed=true;
        if(!action.tick(m))return;
        if(stage==2) {
            filled=Workshop.count(m,"water_bucket")==1 && Workshop.count(m,"bucket")==0;
            if(!filled)throw new IllegalStateException("empty bucket did not fill");
            RunTest.log("pool verified water pickup "+RunTest.bag(m));
            action=PoolCaster.optional(m);RunTest.exercise=action;
            if(action==null)throw new IllegalStateException("no usable shore found");
            stage=3;return;
        }
        if(!filled || !placed || Workshop.count(m,"water_bucket")!=1 || obsidian(m)<1
            || !m.level.getFluidState(start.east(6)).isEmpty() || m.player.isInWater() || m.player.isInLava())
            throw new IllegalStateException("missing real water retrieval or solidification "+RunTest.bag(m)+" "+obsidian(m));
        RunTest.done(m,"PASS pool filled, poured, recovered water, cooled "+obsidian(m)+" source blocks "+RunTest.bag(m));
    }
}
