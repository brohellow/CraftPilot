package cn.craftpilot;
import com.google.gson.*;
import java.util.*;
import java.util.regex.*;

/** Only declarative, bounded operations are accepted from the model or skill library. */
record Directive(String op,String item,int n,int x,int y,int z){
    static final String PROMPT="""
        将一个我的世界生存任务转为可执行的动作序列。输出纯 JSON {"steps":[...]}，最多 16 步，不要解释。
        可用能力如下，只选择用户请求的动作和必要准备。
        {"op":"walk","x":6,"y":0,"z":-2} 相对本步开始的脚下格导航。东+x，南+z，西-x，北-z。水平不超过24，竖直不超过6。
        {"op":"gather","item":"log","n":3} 在附近找树、寻路、挖木并拾取，直到背包至少有 n 个原木。
        {"op":"craft","item":"wooden_pickaxe","n":1} 自动使用已有材料，必要时会制作木板、木棍、工作台并摆放工作台。无需写子配方。
        {"op":"equip","item":"wooden_pickaxe","n":1} 将已有物品换到第 n 格快捷栏并选中，n=1..9。
        item 是英文原版物品ID，不带 minecraft:。支持 planks,stick,crafting_table,wooden_pickaxe,wooden_axe,stone_pickaxe,chest,furnace,torch 等。
        数量 n 是背包内的目标总数。从零做一把木镐、木斧、木剑、石镐、石斧、石剑、熔炉、工作台或箱子只需一个 craft 步骤，会根据缺口自动补料，不要重复写前置工具；只有用户明确要砍树或从零开始才可添加 gather。
        遇到建筑任务输出 {"steps":[{"op":"design"}]}。若无法实现，返回 {"steps":[]}，严禁伪造完成。
        """;
    static Directive make(String op,String item,int n){return new Directive(op,item,n,0,0,0);}
    boolean valid(){
        if(op==null||item==null||!item.matches("[a-z0-9_]{0,48}"))return false;
        return switch(op){
            case "waypoint" -> n==0 && item.isEmpty() && Math.abs((long)x)<30000000 && Math.abs((long)z)<30000000 && y>=-64 && y<=319;
            case "walk" -> x>=-24&&x<=24&&z>=-24&&z<=24&&y>=-6&&y<=6;
            case "gather" -> n>=1&&n<=16&&item.equals("log");
            case "craft" -> n>=1&&n<=64&&Workshop.supports(item);
            case "equip" -> n>=1&&n<=9&&!item.isBlank();
            case "design" -> true;
            default -> false;
        };
    }
    static List<Directive> parse(String raw){
        JsonArray arr=JsonParser.parseString(raw).getAsJsonObject().getAsJsonArray("steps");
        if(arr==null || arr.size()>16 || arr.isEmpty())throw new IllegalArgumentException("任务无法分解为已支持的动作");
        var out=new ArrayList<Directive>();
        for(var entry:arr){
            var o=entry.getAsJsonObject();
            String op=o.get("op").getAsString();
            String item=o.has("item")?o.get("item").getAsString().replaceFirst("^minecraft:",""):"";
            Directive d=switch(op){
                case "waypoint" -> throw new IllegalArgumentException("绝对坐标只能由本地口令指定");
                case "walk" -> new Directive("walk","",0,Action.number(o,"x",-24,24),Action.number(o,"y",-6,6),Action.number(o,"z",-24,24));
                case "design" -> make("design","",0);
                default -> make(op,item,Action.number(o,"n",1,64));
            };
            if(!d.valid() || (d.op.equals("design") && arr.size()!=1))throw new IllegalArgumentException("任务中有不支持的操作");
            out.add(d);
        }
        return List.copyOf(out);
    }
    static boolean building(String g){
        return g.matches("(?is).*(皇宫|宫殿|宫阙|建筑|寺庙|亭子|楼阁|宝塔|城堡|别墅|宫廷|院子|庭院|凉亭|桥梁|灯塔|神殿|宫门|palace|castle|pagoda|pavilion|build a .*house).*")
            || g.matches("(?is).*(建|造|盖|搭|修|设计|做).*(楼|殿|桥|塔|房|院|亭|住宅|花园|水榭|庄园|府邸|小镇|长城|教堂|城门|围墙|基地|港口|码头).*");
    }
    static boolean mayGather(String g){
        return g.matches("(?is).*(砍树|原木|采木|伐木|收集木|从零|白手起家|空手|chop|harvest wood|gather (wood|logs)|from scratch).*")
            && !g.matches("(?is).*(不要|不许|别|不砍|禁止|不能|不挖|不采|不破坏|不准|无需|只用|仅用|只使用|仅使用|已有材料|without|only|don't|do not).*");
    }
    static boolean fromScratch(String goal){
        return mayGather(goal) && goal.matches("(?is).*(从零|白手起家|空手|from scratch).*");
    }
    boolean relevant(String goal){
        return switch(op){
            case "gather" -> mayGather(goal);
            case "walk" -> goal.matches(".*(走|寻路|导航|前往|移动).*");
            case "equip" -> goal.matches(".*(装备|手持|换到|快捷栏).*");
            case "craft" -> goal.matches(".*(合成|制作|做|工作台|工具).*");
            default -> false;
        };
    }
    static List<Directive> local(String goal){
        String g=goal.strip().replaceAll("\\s+","");
        var coords=Pattern.compile("(?:前往|跑到|导航到|走到)坐标[：:]?(-?[0-9]{1,8})[,，](-?[0-9]{1,3})[,，](-?[0-9]{1,8})").matcher(g);
        if(coords.matches())return List.of(new Directive("waypoint","",0,Integer.parseInt(coords.group(1)),Integer.parseInt(coords.group(2)),Integer.parseInt(coords.group(3))));
        var request=Pattern.compile("(?:帮我|给我)?(?:从零开始|从零|空手|白手起家)[，,]?(?:做|制作|合成|造)(?:一把|1把|一个|1个)?(木镐|木斧|木剑|石镐|石斧|石剑|工作台|箱子|熔炉)(?:[，,]?(?:并|然后|再)?装备(?:到)?(?:快捷栏)?第?([1-9])格)?[。！!]?").matcher(g);
        if(request.matches()){
            var craft=local("合成"+request.group(1)).getFirst();
            return request.group(2)==null?List.of(craft):
                List.of(craft,make("equip",craft.item,Integer.parseInt(request.group(2))));
        }
        var m=Pattern.compile("(?:走到|寻路|导航|移动到)(-?\\d{1,2})[,，](-?\\d)[,，](-?\\d{1,2})").matcher(g);
        if(m.matches())return List.of(new Directive("walk","",0,Integer.parseInt(m.group(1)),Integer.parseInt(m.group(2)),Integer.parseInt(m.group(3))));
        m=Pattern.compile("(?:采集|收集)(\\d{1,2})(?:个|块)?原木").matcher(g);
        if(m.matches())return List.of(make("gather","log",Integer.parseInt(m.group(1))));
        m=Pattern.compile("(合成|制作|装备)(\\d{1,2})?(?:个|把|根|块)?([a-z_]+|木板|木棍|工作台|木镐|木斧|木剑|石镐|石斧|箱子|熔炉|火把|弓|箭|铁镐|铁剑|石剑|钻石镐|铁头盔|铁胸甲|铁护腿|铁靴子|盾牌|铁桶|末影之眼|烈焰粉|打火石)(?:到第?(\\d)格?)?").matcher(g);
        if(!m.matches())return List.of();
        String id=switch(m.group(3)){
            case "木板" -> "planks";case "木棍" -> "stick";case "工作台" -> "crafting_table";
            case "木镐" -> "wooden_pickaxe";case "木斧" -> "wooden_axe";case "木剑" -> "wooden_sword";
            case "石斧" -> "stone_axe";case "石镐" -> "stone_pickaxe";case "箱子" -> "chest";case "熔炉" -> "furnace";case "火把" -> "torch";
            case "弓" -> "bow";
            case "箭" -> "arrow";
            case "铁镐" -> "iron_pickaxe";
            case "铁剑" -> "iron_sword";
            case "石剑" -> "stone_sword";
            case "钻石镐" -> "diamond_pickaxe";
            case "铁头盔" -> "iron_helmet";
            case "铁胸甲" -> "iron_chestplate";
            case "铁护腿" -> "iron_leggings";
            case "铁靴子" -> "iron_boots";
            case "盾牌" -> "shield";
            case "铁桶" -> "bucket";
            case "末影之眼" -> "ender_eye";
            case "烈焰粉" -> "blaze_powder";
            case "打火石" -> "flint_and_steel";
            default -> m.group(3);
        };
        boolean equip=m.group(1).equals("装备");
        String n=m.group(equip?4:2);
        return List.of(make(equip?"equip":"craft",id,n==null?1:Integer.parseInt(n)));
    }
}

