package cn.craftpilot;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

final class WindowsTools {
    private static Path path(Brain b){
        if(b==null||!b.endpoint().startsWith("https://"))throw new IllegalStateException("只支持已选的 HTTPS 服务");
        return Journal.HOME.resolve("credentials").resolve(UUID.nameUUIDFromBytes((b.endpoint()+"|"+b.model()).getBytes(StandardCharsets.UTF_8))+".dat");
    }
    private static String run(String script,String input,int deadline)throws Exception{
        String root=System.getenv("SystemRoot");
        if(root==null)throw new IllegalStateException("该功能需要 Windows");
        var exe=Path.of(root,"System32","WindowsPowerShell","v1.0","powershell.exe");
        String code="$ErrorActionPreference='Stop'; [Console]::OutputEncoding=[Text.UTF8Encoding]::new($false); "+script;
        var proc=new ProcessBuilder(exe.toString(),"-NoLogo","-NoProfile","-NonInteractive","-WindowStyle","Hidden","-Command",code)
            .redirectError(ProcessBuilder.Redirect.DISCARD).start();
        try{
            var writer=CompletableFuture.runAsync(()->{
                try(var out=proc.getOutputStream()){out.write((input+"\n").getBytes(StandardCharsets.UTF_8));}
                catch(java.io.IOException e){throw new CompletionException(e);}
            },Thread::startVirtualThread);
            var output=CompletableFuture.supplyAsync(()->{
                try{return proc.getInputStream().readNBytes(32768);}catch(java.io.IOException e){throw new CompletionException(e);}
            });
            if(!proc.waitFor(deadline,TimeUnit.SECONDS)||proc.exitValue()!=0)throw new IllegalStateException("本机组件不可用");
            writer.get(1,TimeUnit.SECONDS);
            return new String(output.get(2,TimeUnit.SECONDS),StandardCharsets.UTF_8).strip();
        }finally{if(proc.isAlive())proc.destroyForcibly();}
    }
    static String dictate(byte[] pcm)throws Exception{
        return run("Add-Type -AssemblyName System.Speech; $s=[System.Speech.Recognition.SpeechRecognitionEngine]::new(); "+
            "$a=[IO.MemoryStream]::new([Convert]::FromBase64String([Console]::ReadLine())); try { "+
            "$s.LoadGrammar([System.Speech.Recognition.DictationGrammar]::new()); "+
            "$f=[System.Speech.AudioFormat.SpeechAudioFormatInfo]::new(16000,[System.Speech.AudioFormat.AudioBitsPerSample]::Sixteen,[System.Speech.AudioFormat.AudioChannel]::Mono); "+
            "$s.SetInputToAudioStream($a,$f); $r=$s.Recognize(); if($r){[Console]::Write($r.Text)} } finally { $s.Dispose(); $a.Dispose() }",
            Base64.getEncoder().encodeToString(pcm),14);
    }
    static String voice()throws Exception{
        return run("Add-Type -AssemblyName System.Speech; $s=[System.Speech.Recognition.SpeechRecognitionEngine]::new(); try { $s.LoadGrammar([System.Speech.Recognition.DictationGrammar]::new()); $s.SetInputToDefaultAudioDevice(); $r=$s.Recognize([TimeSpan]::FromSeconds(6)); if($r){[Console]::Write($r.Text)} } finally { $s.Dispose() }","",14);
    }
    static void keep(Brain b)throws Exception{
        var f=path(b);
        if(b.session().isEmpty())throw new IllegalStateException("请先在模型设置粘贴并保存本次密钥");
        String encoded=run("$v=[Console]::ReadLine(); $secure=ConvertTo-SecureString -String $v -AsPlainText -Force; [Console]::Write((ConvertFrom-SecureString -SecureString $secure))",b.session(),8);
        if(!encoded.matches("[a-fA-F0-9]{64,24000}"))throw new IllegalStateException("无法保管");
        Files.createDirectories(f.getParent());Files.writeString(f,encoded); 
    }
    static String read(Brain b)throws Exception{
        var f=path(b);
        if(Files.size(f)>24000)throw new IllegalStateException("无效的凭据");
        String key=run("$s=ConvertTo-SecureString -String ([Console]::ReadLine()); $c=[Net.NetworkCredential]::new('local',$s); [Console]::Write($c.Password)",Files.readString(f),8);
        if(!key.matches("[!-~]{1,4096}"))throw new IllegalStateException("密钥无效");
        return key;
    }
    static void forget(Brain b)throws Exception{Files.deleteIfExists(path(b));}
}
