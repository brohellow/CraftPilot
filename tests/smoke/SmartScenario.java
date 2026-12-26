package cn.craftpilot;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.item.Items;
import static cn.craftpilot.RunTest.*;

final class SmartScenario {
    static BlockPos home,stopped;
    static boolean external;
    static int start,sprinted,air;
    static void startRun(Minecraft m,String command){
        start=ticks;sprinted=air=0;Pilot.start(m,command,false);stage++;
    }
    static Object setting(String name)throws Exception{
        var api=Class.forName("cheesecake.api.CheesecakeAPI");
        Object s=api.getMethod("getSettings").invoke(null);
        Object field=s.getClass().getField(name).get(s);
        return field.getClass().getField("value").get(field);
    }
    static Object before;
    static void check(boolean ok,String why){if(!ok)throw new IllegalStateException(why+" / "+Pilot.status);}
    static void advance(Minecraft m)throws Exception{
        var p=m.player;var s=m.getSingleplayerServer();
        if(!last.equals(Pilot.status)||ticks%120==0){
            last=Pilot.status;log("stage="+stage+" "+p.blockPosition().toShortString()+" "+last+" "+bag(m));
        }
        if(wait-->0)return;
        boolean smart=mode.equals("smart");
        if((stage==9||stage==10) && Pilot.active()){
            if(p.isSprinting())sprinted++;
            if(!p.onGround())air++;
        }
        if(stage==2 && Pilot.active()){
            if(Pilot.status.contains("Cheesecake")){
                external=true;
                check(Boolean.FALSE.equals(setting("allowBreak"))&&Boolean.FALSE.equals(setting("allowPlace")),"unsafe");
            }
            if(p.blockPosition().distSqr(home)>=9 && p.onGround()){
                Pilot.stop(m,"测试急停");Journal.flush();
                check(!smart||external&&before.equals(setting("allowBreak")),"engine or restore");
                stage++;wait=12;
            }
            return;
        }
        if(Pilot.active() || m.gui.screen()!=null || m.gui.overlay()!=null || !p.onGround())return;
        switch(stage){
            case 0 -> {
                check(smart==Navigator.enhanced(),"wrong backend");
                if(smart)before=setting("allowBreak");
                home=p.blockPosition();
                s.execute(()->{
                    var l=s.overworld();
                    for(int i=0;i<3;i++)for(int z=-2;z<=2;z++)l.setBlockAndUpdate(home.offset(7,i,z),Blocks.BRICKS.defaultBlockState());
                    for(int i=0;i<5;i++)l.setBlockAndUpdate(home.east(39).above(i),Blocks.OAK_LOG.defaultBlockState());
                    for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)l.setBlockAndUpdate(home.east(39).offset(x,5,z),Blocks.OAK_LEAVES.defaultBlockState());
                    for(int x=31;x<=41;x++)for(int z=-4;z<=4;z++)l.setBlockAndUpdate(home.offset(x,-1,z),Blocks.STONE.defaultBlockState());
                });stage++;wait=25;
            }
            case 1 -> {Pilot.start(m,"寻路18,0,0",false);stage++;}
            case 2 -> throw new IllegalStateException("did not move / "+Pilot.status);
            case 3 -> {stopped=p.blockPosition();stage++;wait=20;}
            case 4 -> {check(stopped.equals(p.blockPosition())&&stopped.distSqr(home)<100,"stop failed");Pilot.resume(m);stage++;}
            case 5 -> {
                check(p.blockPosition().equals(home.east(18)),"resume");
                check(m.level.getBlockState(home.east(7)).is(Blocks.BRICKS),"damaged wall");
                log("PASS detour + stop + resume external="+external);
                home=p.blockPosition();
                stage=8;startRun(m,"寻路0,0,24");
            }
            case 6 -> {
                check(p.getInventory().isEmpty()&&m.level.getBlockState(home.east(21)).is(Blocks.OAK_LOG),"unexpected harvesting");
                Pilot.start(m,"从零做石镐并装备到第2格",false);stage++;
            }
            case 7 -> {
                check(p.getInventory().getSelectedSlot()==1 && p.getMainHandItem().is(Items.STONE_PICKAXE),"stone pickaxe");
                check(Workshop.count(m,"wooden_pickaxe")==1,"missing intermediate pick");
                Pilot.start(m,"从零做石镐并装备到第2格",false);stage++;
            }
            case 8 -> {
                check(Workshop.count(m,"stone_pickaxe")==1 && Pilot.status.contains("复用成功"),"duplicate");
                done(m,"PASS "+mode+" "+bag(m));
            }
            case 9 -> {
                log("SPRINT ticks="+(ticks-start)+" sprint="+sprinted+" air="+air);
                check(p.blockPosition().equals(home.south(24)) && sprinted>15 && air>=10 && ticks-start<100,"sprint jump");
                check(!m.options.keySprint.isDown()&&!m.options.keyJump.isDown()&&!m.options.keyUp.isDown(),"keys stuck");
                s.execute(()->{
                    var l=s.overworld();
                    for(int i=1;i<24;i++)l.setBlockAndUpdate(home.south(i).above(2),Blocks.BRICKS.defaultBlockState());
                });stage=11;wait=12;
            }
            case 11 -> {stage=9;startRun(m,"跑到坐标"+home.toShortString());}
            case 10 -> {
                log("LOW CEILING ticks="+(ticks-start)+" sprint="+sprinted+" air="+air);
                check(p.blockPosition().equals(home) && sprinted>15 && air==0,"low ceiling");
                Pilot.start(m,"合成石镐",false);stage=6;
            }
        }
    }
}
