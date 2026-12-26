package cn.craftpilot;
import net.minecraft.world.phys.Vec3;
public class BattleCheck {
    static void check(Vec3 target,Vec3 lead){
        Vec3 shot=Combat.Shot.aim(target,lead);
        if(shot==null || Math.abs(shot.length()-3)>.001)throw new AssertionError("speed "+shot);
        Vec3 p=Vec3.ZERO,v=shot;
        double miss=Double.MAX_VALUE;
        for(int i=0;i<65;i++){
            var a=p.subtract(target.add(lead.scale(i)));
            var b=v.subtract(lead);
            double t=Math.max(0,Math.min(1,-a.dot(b)/b.lengthSqr()));
            miss=Math.min(miss,a.add(b.scale(t)).length());
            p=p.add(v);v=v.scale(.99).add(0,-.05,0);
        }
        if(miss>.012)throw new AssertionError("miss "+miss);
        System.out.println("PASS  d="+target+" v="+lead+" miss="+miss);
    }
    public static void main(String[] args){
        check(new Vec3(15,1,2),Vec3.ZERO);
        check(new Vec3(30,45,0),Vec3.ZERO);
        check(new Vec3(-10,20,72),Vec3.ZERO);
        check(new Vec3(70,-10,-12),new Vec3(-.35,.12,.43));
        check(new Vec3(-32,16,4),new Vec3(.18,0,-.7));
        if(Combat.Shot.aim(new Vec3(450,90,50),Vec3.ZERO)!=null)throw new AssertionError("unreachable");
        for(String s:new String[]{"food","defend","eat","ender_pearl","blaze_rod","arrow","string","feather"})new Combat(s,1);
        try{new Combat("player",1);throw new AssertionError("player targeted");}catch(IllegalArgumentException expected){}
        System.out.println("PASS unreachable shot + allowed goals");
    }
}
