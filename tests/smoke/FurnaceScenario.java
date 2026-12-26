package cn.craftpilot;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.inventory.FurnaceMenu;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;

/** Two-JVM fixture. A pre-existing furnace contains ore we must never touch. */
final class FurnaceScenario {
    static int stage,wait;
    static BlockPos other;
    static RunStep task;
    static boolean stopped;
    static void advance(Minecraft m){
        if(!Boolean.getBoolean("pilot.sandbox")||!Sense.solo(m))throw new IllegalStateException("fixture guard");
        if(wait-->0)return;
        var server=m.getSingleplayerServer();
        var p=m.player;
        boolean restart=Boolean.getBoolean("pilot.furnaceRestart");
        if(stage==0){
            if(!p.onGround()||m.gui.overlay()!=null||m.gui.screen()!=null)return;
            other=p.blockPosition().east();
            if(restart){
                task=Smelter.pendingRecovery(m);
                if(task==null)throw new IllegalStateException("no journaled batch after client restart");
                RunTest.log("restored furnace journal "+RunTest.bag(m));
                RunTest.exercise=task;stage=3;return;
            }
            server.execute(()->{
                var level=server.overworld();var user=server.getPlayerList().getPlayers().getFirst();
                level.setBlockAndUpdate(other,Blocks.FURNACE.defaultBlockState());
                var foreign=(FurnaceBlockEntity)level.getBlockEntity(other);
                foreign.setItem(0,new ItemStack(Items.RAW_IRON,5));foreign.setChanged();
                user.getInventory().add(new ItemStack(Items.FURNACE));
                user.getInventory().add(new ItemStack(Items.COAL,2));
                user.getInventory().add(new ItemStack(Items.RAW_IRON,4));
            });
            stage++;wait=15;return;
        }
        if(stage==1){
            if(Smelter.nearby(m)||Smelter.pendingRecovery(m)!=null)throw new IllegalStateException("accepted foreign furnace");
            task=new Smelter("raw_iron","iron_ingot",4);RunTest.exercise=task;stage++;return;
        }
        if(stage==2 && p.containerMenu instanceof FurnaceMenu menu && menu.getSlot(2).hasItem() && menu.getSlot(0).hasItem()){
            task.cancel(m);Journal.flush();
            RunTest.log("leaving one finished ingot and three ores for restart");
            if(Smelter.pendingRecovery(m)==null)throw new IllegalStateException("no pending batch");
            RunTest.done(m,"PASS furnace stop with materials pending");return;
        }
        if(RunTest.ticks%50==0)RunTest.log("furnace step="+stage+" "+task.status()+" "+RunTest.bag(m));
        if(!task.tick(m))return;
        if(stage==3){
            int ingots=Workshop.count(m,"iron_ingot"),raw=Workshop.count(m,"raw_iron");
            if(ingots+raw!=4||ingots==0||Smelter.pendingRecovery(m)!=null||!Smelter.nearby(m))
                throw new IllegalStateException("bad recovery "+RunTest.bag(m));
            RunTest.log("recovered "+RunTest.bag(m));
            task=new Smelter("raw_iron","iron_ingot",4);RunTest.exercise=task;stage++;wait=8;return;
        }
        if(stage!=4)throw new IllegalStateException("did not see partial batch");
        boolean safe=server.submit(()->{
            var entity=server.overworld().getBlockEntity(other);
            return entity instanceof FurnaceBlockEntity foreign&&foreign.getItem(0).getCount()==5&&foreign.getItem(0).is(Items.RAW_IRON);
        }).join();
        if(!safe||Workshop.count(m,"iron_ingot")!=4||Workshop.count(m,"raw_iron")!=0||Smelter.pendingRecovery(m)!=null)
            throw new IllegalStateException("foreign furnace changed or item count incorrect");
        RunTest.done(m,"PASS furnace JVM restart, foreign furnace intact, all ingots verified "+RunTest.bag(m));
    }
}
