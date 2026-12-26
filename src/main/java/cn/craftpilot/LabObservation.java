package cn.craftpilot;
import net.minecraft.client.Minecraft;
final class LabObservation implements RunStep{
    int ticks;
    public boolean tick(Minecraft m){
        if(!Control.lab(m)||!"lab-xp".equals(System.getProperty("pilot.run")))throw new IllegalStateException("仅限隔离实验");
        if(++ticks<160){
            var targets=m.level.getEntitiesOfClass(net.minecraft.world.entity.monster.zombie.Zombie.class,m.player.getBoundingBox().inflate(3),z->z.isAlive()&&z.isNoAi());
            if(targets.size()==1)Combat.melee(m,targets.getFirst());
            return false;
        }
        return true;
    }
    public String status(){return "收集口观察 "+ticks+"/160";}
}
