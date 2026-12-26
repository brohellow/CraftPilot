package cn.craftpilot;
import java.util.Map;
import net.minecraft.client.Minecraft;

/** CPU time slices are cooperative. The client thread, never a worker, reads live level state. */
final class Perf {
    static long worst;
    private static long slowest,framesTotal,overBudget;
    static void resetFrames(){slowest=framesTotal=overBudget=0;}
    static void frame(long start){
        long micros=(System.nanoTime()-start)/1000;
        slowest=Math.max(slowest,micros);framesTotal++;
        if(micros>2000)overBudget++;
    }
    static Map<String,Long> frames(){return Map.of("ticks",framesTotal,"worstMicros",slowest,"above2ms",overBudget);}
    private static long window=-1,windowStart,recorded;
    private static int frames,over;
    static long slice(){return System.nanoTime()+1_450_000L;}
    static boolean expired(long deadline){return System.nanoTime()>=deadline;}
    static void record(Minecraft m,String kind,long start,int visited){
        long us=(System.nanoTime()-start)/1000;
        long now=System.nanoTime();
        if(window<0||now-windowStart>60_000_000_000L){
            windowStart=now;window=0;frames=over=0;
        }
        frames++;if(us>2000)over++;
        boolean peak=us>worst;
        worst=Math.max(worst,us);window=Math.max(window,us);
        if(!peak&&now-recorded<10_000_000_000L)return;
        recorded=now;
        var info=Map.of("micros",us,"totalNodes",visited,"kind",kind,"peakMicros",worst,"windowMaxMicros",window,"samples",frames,"over2ms",over);
        if(Pilot.run!=null&&Pilot.run.j.recorder!=null)Pilot.run.j.recorder.write(m,Pilot.run.j,"path_peak",info);
        if(Pilot.job!=null)Pilot.job.event("path_peak",info);
    }
}
