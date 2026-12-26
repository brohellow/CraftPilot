package cn.craftpilot;

import javax.sound.sampled.*;
import java.io.ByteArrayOutputStream;
import java.util.function.Consumer;

final class PushToTalk {
    static boolean enabled;
    volatile boolean released,cancelled;
    void start(Consumer<String> complete){
        Thread.startVirtualThread(()->{
            String result="";
            try{
                AudioFormat format=new AudioFormat(16000,16,1,true,false);
                var audio=new ByteArrayOutputStream();
                try(var mic=AudioSystem.getTargetDataLine(format)){
                    if(released)return;
                    mic.open(format);
                    if(released)return;
                    mic.start();
                    long until=System.nanoTime()+8_000_000_000L;
                    byte[] buf=new byte[2048];
                    while(!released&&System.nanoTime()<until&&audio.size()<256000){
                        int n=Math.min(buf.length,mic.available())&~1;
                        if(n==0){Thread.sleep(10);continue;}
                        audio.write(buf,0,mic.read(buf,0,n));
                    }
                }
                if(!cancelled&&audio.size()>=6400)result=WindowsTools.dictate(audio.toByteArray());
            }catch(Exception ignored){}
            finally{released=true;if(!cancelled)complete.accept(result);}
        });
    }
}
