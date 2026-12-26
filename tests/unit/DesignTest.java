package cn.craftpilot;

import java.util.*;

/** Exercises the model-facing grammar without starting a client or a model. */
public final class DesignTest {
    private static void reject(String input){
        try {Design.parse(input);throw new AssertionError("accepted "+input);}
        catch(IllegalArgumentException expected){}
    }
    private static void validate(Design design) {
        Set<String> seen=new HashSet<>();
        int layer=-1;
        for (var c:design.cells()){
            assert c.y()>=layer && c.y()<=31 && c.x()>=-24 && c.x()<=24 && c.z()>=0 && c.z()<=48;
            layer=c.y();
            assert seen.add(c.x()+","+c.y()+","+c.z());
            assert Design.allowed(c.block()) && !c.stage().isBlank();
        }
        assert layer>=0 && seen.size()<=25000;
    }
    public static void main(String[] args){
        for(String type:List.of("hall","house","dome","tower","pavilion","gate","room","wall","pillar",
            "arcade","bridge","plaza","garden","pool","box")){
            validate(Design.parse("{\"parts\":[{\"type\":\""+type+"\",\"x\":-24,\"z\":48}]}"));
        }
        String complex="""
            {"title":"双塔天文馆","wall":"white_concrete","roof":"blue_concrete","parts":[
              {"type":"dome","x":0,"z":20,"w":15,"d":15,"h":8},
              {"type":"tower","x":-10,"z":10,"w":7,"d":7,"h":10},
              {"type":"tower","x":10,"z":10,"w":7,"d":7,"h":10},
              {"type":"pool","x":0,"z":5,"w":15,"d":5,"h":3}]}
            """;
        var d=Design.parse(complex);validate(d);
        assert d.equals(Design.parse(complex));
        assert d.cells().stream().anyMatch(c->c.block().equals("blue_concrete"));
        assert d.cells().stream().noneMatch(c->c.x()==0 && c.z()==13 && c.y()>=1 && c.y()<=2);
        assert d.cells().stream().mapToInt(Design.Cell::x).sum()==0;
        reject("null");reject("{\"parts\":[]}");reject("{\"parts\":[{\"type\":\"delete\"}]}");
        reject("{\"wall\":\"tnt\",\"parts\":[{\"type\":\"box\"}]}");
        reject("{\"parts\":[{\"type\":\"tower\",\"x\":24.1}]}");
        reject("{\"parts\":[{\"type\":\"tower\",\"y\":31}]}");
        reject("{\"parts\":[{\"type\":\"box\",\"w\":49,\"d\":49,\"h\":20}]}");
        System.out.println("PASS design: components, symmetry, entrance, bounds, palette, deduplication");
    }
}
