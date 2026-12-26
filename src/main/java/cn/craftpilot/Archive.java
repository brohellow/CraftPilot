package cn.craftpilot;
import java.util.*;
import java.nio.file.*;
import java.time.*;
final class Archive {
    static Path pinPath(Path f){return f.resolveSibling(f.getFileName()+".keep");}
    static boolean eligible(Path f){
        try{
            return f.getParent().equals(Reports.dir)&&f.getFileName().toString().matches("[0-9]{10,16}-[a-f0-9-]{36}(-task)?[.]jsonl")
                &&Files.isRegularFile(f,LinkOption.NOFOLLOW_LINKS)&&!Files.exists(pinPath(f))
                &&Files.getLastModifiedTime(f).toInstant().isBefore(Instant.now().minus(Duration.ofDays(30)));
        }catch(Exception e){return false;}
    }
    static List<Path> candidates(){
        try(var files=Files.list(Reports.dir)){return files.filter(Archive::eligible).sorted().toList();}
        catch(Exception e){return List.of();}
    }
    static void pin(Path f){try{if(eligible(f))Files.createFile(pinPath(f));}catch(Exception e){throw new IllegalStateException("无法写入保留标记");}}
    static int move(List<Path> files){
        int n=0;Path folder=Journal.HOME.resolve("archive");
        try{
            if(Files.isSymbolicLink(folder))throw new IllegalStateException();
            Files.createDirectories(folder);
            for(var f:files)if(eligible(f)){Files.move(f,folder.resolve(f.getFileName()));n++;}
        }catch(Exception e){throw new IllegalStateException("已归档 "+n+" 份，其余保留");}
        return n;
    }
}
