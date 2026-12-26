package cn.craftpilot;
import java.util.Map;
import net.minecraft.client.Minecraft;
final class Perf {
    static long worst;
    static void record(Minecraft m,String kind,long start,int visited){
        long us=(System.nanoTime()-start)/1000;
        if(us<=worst)return;worst=us;
        var info=Map.of("micros",us,"totalNodes",visited,"kind",kind);
        if(Pilot.run!=null)Pilot.run.j.recorder.write(m,Pilot.run.j,"path_peak",info);
        if(Pilot.job!=null)Pilot.job.event("path_peak",info);
    }
}
