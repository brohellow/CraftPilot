package cn.craftpilot;
import com.google.gson.*;
import java.util.*;
import java.util.regex.*;

/** Only declarative, bounded operations are accepted from the model or skill library. */
record Directive(String op,String item,int n,int x,int y,int z){
    static String prompt(String goal,boolean community){
        var text=new StringBuilder("""
            你控制 Minecraft 单人角色。按用户目标和当前状态规划，返回纯 JSON {"steps":[{"op":"craft","item":"stone_pickaxe","n":1}]}。
            只输出必要动作，最多16步，一次给出可连续执行的步骤。item 为英文原版ID，n为整数1..64。没有可行方案返回 {"steps":[]}。
            walk 使用相对脚下的 x,y,z 整数，东+x南+z，水平±24，垂直±6。find 用方块ID靠近48格内目标，床可写 bed。
            gather log 至多16，pickup 物品ID捡掉落物，craft 物品ID自动补子配方和工作台，equip 物品ID n为快捷栏1..9。
            craft 支持常用原版有序与无序配方，如书、床、船、红石火把、活塞、漏斗、指南针。需备好原料。捡地面物只用pickup，不能砍树代替。要求新捡时n为已有加新增，原木合计各种原木。
            mine stone_material/coal/raw_iron/raw_copper/raw_gold/diamond/flint/gravel/obsidian/redstone/lapis_lazuli/emerald。
            smelt 填原料ID log/raw_iron/raw_gold/raw_copper/beef/mutton/porkchop/chicken/rabbit/cod/salmon/potato/cobblestone/sand，需自有熔炉与燃料。
            hunt food/feather/string/arrow/ender_pearl/blaze_rod。act 的item选 eat/defend/torch放火把/water装水/shore上岸/return返回矿道/retrieve取回熔炼物/sleep，n=1。
            除特别说明外 n 为背包成品目标总数，考虑已有数量。只有用户授权才能采挖、战斗或改变世界。禁止命令、代码、编造坐标或完成状态。
            """);
        if(local(goal).stream().anyMatch(d->d.op().equals("waypoint")))text.append("用户已指定绝对坐标，请只输出一个op为user_waypoint的动作，不要返回数字或相对位移。");
        if(community)text.append("farm 填目标作物小写ID，n为新增数，收割附近农田并尝试补种。follow 填生物ID，n为跟随秒数1..60。");
        if(goal.matches("(?is).*(鱼|钓|喂|繁殖|动物|牲畜|fish|feed|breed).*"))
            text.append("feed cow/sheep/pig/chicken/rabbit/goat/horse/donkey/llama/camel 喂食不同动物，fish fish 钓鱼，n=1..8。");
        if(goal.matches("(?is).*(箱|桶|存入|取出|deposit|take|store|chest|barrel).*"))
            text.append("deposit 或 take 仅存入或取出准星所指普通箱子或木桶，item 必须精确，n 是转移数。");
        if(fromScratch(goal))text.append("从零做单个木石镐斧剑、工作台、箱子或熔炉时只要一个craft步骤，会自动补料。其他目标列出全部必要准备。");
        if(goal.matches("(?is).*(火把|木炭|照明|charcoal|torch).*"))
            text.append("制作火把用煤或木炭和木棍。无煤先做熔炉，保留原木作原料，planks作燃料，smelt log 目标为木炭总数，craft torch 每批4支。");
        return text.toString();
    }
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
            default -> FieldSkills.valid(this);
        };
    }
    static List<Directive> parse(String raw){return parse(raw,"");}
    static List<Directive> parse(String raw,String goal){
        JsonArray arr=JsonParser.parseString(raw).getAsJsonObject().getAsJsonArray("steps");
        if(arr==null || arr.size()>16 || arr.isEmpty())throw new IllegalArgumentException("任务无法分解为已支持的动作");
        var out=new ArrayList<Directive>();
        for(var entry:arr){
            var o=entry.getAsJsonObject();
            String op=o.get("op").getAsString();
            String item=o.has("item")?o.get("item").getAsString().replaceFirst("^minecraft:",""):"";
            Directive d=switch(op){
                case "user_waypoint" -> {
                    var user=local(goal);
                    if(arr.size()!=1||user.size()!=1||!user.getFirst().op().equals("waypoint"))throw new IllegalArgumentException("未指定坐标");
                    yield user.getFirst();
                }
                case "waypoint" -> throw new IllegalArgumentException("绝对坐标只能由本地口令指定");
                case "walk" -> new Directive("walk","",0,Action.number(o,"x",-24,24),Action.number(o,"y",-6,6),Action.number(o,"z",-24,24));
                case "design" -> make("design","",0);
                default -> make(op,item,o.has("n")?Action.number(o,"n",1,64):1);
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
        return g.matches("(?is).*(砍树|原木|采木|伐木|收集木|砍木|木头|采集木|从零|白手起家|空手|chop|harvest wood|gather (wood|logs)|from scratch).*")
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

