package cn.craftpilot;
import java.nio.file.*;
import java.util.*;
public class Check {
    static void reject(String raw){
        try{Action.parse(raw);throw new AssertionError(raw);}catch(RuntimeException ok){}
    }
    public static void main(String[] args) throws Exception {
        var legal=Set.of("progress","food");
        assert "food".equals(RunAdvisor.parse("{\"goal\":\"food\"}",legal));
        for(String invalid:List.of("null","[]","{}","{\"goal\":\"command\"}","{\"goal\":\"food\",\"extra\":true}"))
            assert RunAdvisor.parse(invalid,legal)==null;
        assert !RunAdvisor.local(new Brain("https://example.org/api/chat","fake","CRAFTPILOT_API_KEY",16));
        BattleCheck.main(args);
        assert SurvivalRun.matches("让他独自通关");
        assert SurvivalRun.matches("打败末影龙");
        assert !SurvivalRun.matches("不要打败末影龙");
        assert !SurvivalRun.matches("建造皇宫");
        for(int mask=0;mask<16;mask++)
            assert SurvivalRun.victory((mask&1)!=0,(mask&2)!=0,(mask&4)!=0,(mask&8)!=0)==(mask==11);
        assert SurvivalRun.rodsRequired(0,0)==10;
        assert SurvivalRun.rodsRequired(3,2)==8;
        assert SurvivalRun.rodsRequired(20,0)==0;
        assert SurvivalRun.rodsRequired(15,8)==0;
        assert Directive.local("合成末影之眼").getFirst().item().equals("ender_eye");
        System.out.println("PASS: survival intent, material accounting and all return conditions");
        var empty=new Supply.Stock(0,0,0,0,false,false);
        assert Supply.need("stone_pickaxe",empty).equals(new Supply.Need(3,3,true));
        assert Supply.need("stone_axe",new Supply.Stock(0,0,2,3,true,false)).equals(new Supply.Need(0,3,false));
        assert Supply.need("furnace",new Supply.Stock(0,0,0,3,true,true)).equals(new Supply.Need(0,8,false));
        assert Supply.need("chest",empty).logs()==3;
        var tool=Directive.local("从零做石镐并装备到第2格");
        assert tool.size()==2 && tool.getLast().n()==2 && tool.getFirst().item().equals("stone_pickaxe");
        assert Supply.allowed("从零做石镐",tool.getFirst());
        for(var g:List.of("从零做木镐","只用已有材料从零做石镐","从零做石镐但不挖石","合成石镐","不要从零做石镐"))
            assert !Supply.allowed(g,tool.getFirst());
        assert Directive.local("跑到坐标 -200, 64, 10").getFirst().valid();
        assert !Directive.local("跑到坐标0,350,0").getFirst().valid();
        assert !Directive.mayGather("从零做石镐，只用已有材料");
        System.out.println("PASS: inventory planning, harvesting limits and waypoint validation");
        NavCheck.main(args);WorkshopCheck.run();DesignTest.main(args);
        assert Directive.local("合成木镐").getFirst().item().equals("wooden_pickaxe");
        assert Directive.local("装备石镐到第2格").getFirst().n()==2;
        assert Directive.local("寻路6,0,-3").getFirst().valid();
        assert !Directive.local("寻路27,0,0").getFirst().valid();
        assert Directive.building("帮我造一个皇宫");
        assert !Directive.mayGather("不要砍树，使用已有材料");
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
