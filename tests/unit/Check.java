package cn.craftpilot;
import java.nio.file.*;
import java.util.*;
public class Check {
    static void reject(String raw){
        try{Action.parse(raw);throw new AssertionError(raw);}catch(RuntimeException ok){}
    }
    public static void main(String[] args) throws Exception {
        var plan=Action.hut();
        assert plan.size()==55 && new HashSet<>(plan).size()==55;
        assert plan.stream().filter(p->p.b()==2).count()==25;
        assert plan.stream().noneMatch(p->p.a()==0&&p.c()==-2&&p.b()<2);
        assert Action.parse("{\"op\":\"mine\",\"x\":-1,\"y\":0,\"z\":0}").a()==-1;
        assert Action.local("选第3格").a()==3;
        assert Action.local("放置 1，0，-2").c()==-2;
        for(String s:List.of("{\"op\":\"forward\",\"ticks\":31}","{\"op\":\"wait\",\"ticks\":-1}",
            "{\"op\":\"slot\",\"slot\":1.5}","{\"op\":\"slot\",\"slot\":10}","{\"op\":\"chat\"}",
            "{\"op\":\"mine\",\"x\":1,\"y\":0,\"z\":99}","{\"op\":\"cmd\"}","[]","null"))reject(s);
        Path dir=Files.createTempDirectory("pilot-check-");
        Path config=dir.resolve("pilot.json");
        var b=Brain.load(config);
        assert b.endpoint().equals("http://127.0.0.1:11434/api/chat");
        Files.writeString(config,Files.readString(config).replace("127.0.0.1","example.org"));
        try{Brain.load(config);throw new AssertionError("Remote HTTP accepted");}catch(IllegalArgumentException ok){}
        var memory=new Experience(dir.resolve("history.json"));
        memory.add("flat",Action.local("前进"),"delta=2");
        assert memory.recall("flat").getAsJsonArray().size()==1;
        assert memory.recall("other").getAsJsonArray().isEmpty();
        System.out.println("PASS: plan, parser, bounds, endpoint, experience");
    }
}
