package cn.craftpilot;

import com.google.gson.*;
import java.util.*;
import java.util.regex.*;

record Action(String op, int a, int b, int c) {
    Action(String op) { this(op,0,0,0); }
    static int number(JsonObject o, String key, int lo, int hi) {
        var e=o.get(key);
        if(e==null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isNumber()) throw new IllegalArgumentException(key);
        int n=e.getAsBigDecimal().intValueExact();
        if(n<lo || n>hi) throw new IllegalArgumentException(key);
        return n;
    }
    static Action parse(String raw) {
        var o=JsonParser.parseString(raw.strip()).getAsJsonObject();
        String op=o.get("op").getAsString();
        return switch(op) {
            case "forward","back","left","right","wait" -> new Action(op,number(o,"ticks",1,30),0,0);
            case "turn" -> new Action(op,number(o,"yaw",-180,180),number(o,"pitch",-90,90),0);
            case "slot" -> new Action(op,number(o,"slot",1,9),0,0);
            case "place","mine" -> new Action(op,number(o,"x",-4,4),number(o,"y",-1,4),number(o,"z",-4,4));
            case "jump","hut","done","stop" -> new Action(op);
            default -> throw new IllegalArgumentException("op");
        };
    }
    static Action local(String text) {
        String s=text.replaceAll("\\s+","");
        return switch(s) {
            case "跳","跳跃","跳一下" -> new Action("jump");
            case "前进","向前走" -> new Action("forward",10,0,0);
            case "后退" -> new Action("back",10,0,0);
            case "左移" -> new Action("left",10,0,0);
            case "右移" -> new Action("right",10,0,0);
            case "左转" -> new Action("turn",-90,0,0);
            case "右转" -> new Action("turn",90,0,0);
            case "转身" -> new Action("turn",180,0,0);
            case "建小屋","建房子","建一个小屋","盖房子" -> new Action("hut");
            case "停止" -> new Action("stop");
            default -> {
                Matcher m=Pattern.compile("(?:选|选择|切换到)(?:第)?([1-9])(?:格)?").matcher(s);
                if(m.matches()) yield new Action("slot",Integer.parseInt(m.group(1)),0,0);
                m=Pattern.compile("放置(-?[0-4])[,，](-?[0-4])[,，](-?[0-4])").matcher(s);
                if(m.matches() && Integer.parseInt(m.group(2))>=-1)
                    yield new Action("place",Integer.parseInt(m.group(1)),Integer.parseInt(m.group(2)),Integer.parseInt(m.group(3)));
                yield null;
            }
        };
    }
    // Door to the north. Build corners before their neighbours to keep sight lines clear.
    static List<Action> hut() {
        List<Action> out=new ArrayList<>();
        for(int y=0;y<=2;y++) for(int r=2;r>=(y==2?0:2);r--)
            for(int sum=2*r;sum>=r;sum--) for(int x=-r;x<=r;x++) for(int z=-r;z<=r;z++) {
                if(Math.max(Math.abs(x),Math.abs(z))!=r || Math.abs(x)+Math.abs(z)!=sum)continue;
                if(x==0 && z==-2 && y<2)continue;
                out.add(new Action("place",x,y,z));
            }
        return out;
    }
}
