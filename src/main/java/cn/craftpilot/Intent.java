package cn.craftpilot;
import java.util.*;
import java.util.regex.*;
import net.minecraft.client.Minecraft;

final class Intent {
    static final String NUM="[零一二两三四五六七八九十0-9]{1,3}";
    static String digits(String g){
        var matcher=Pattern.compile("[零一二两三四五六七八九十]+(?=步|点|个|根|块|支|组|次|轮|项|格|把|份|颗|瓶|原木|木头|火把)").matcher(g);
        return matcher.replaceAll(m->{
            var s=m.group().replace('两','二');int t=s.indexOf('十');var cn="零一二三四五六七八九";
            if(t<0)return s.length()==1?""+cn.indexOf(s):s;
            if(t>1||s.length()-t>2)return s;
            return ""+((t==0?1:cn.indexOf(s.charAt(0)))*10+(t==s.length()-1?0:cn.indexOf(s.charAt(t+1))));
        });
    }
    static final Pattern SUPPLY=Pattern.compile("(原木|木板|火把|木棍|[a-z_]+)(?:少于|不足|低于)([0-9]{1,2})(?:个|支|块|根)?(?:就|时)?(?:补齐|补足|补到)(?:([0-9]{1,2})(?:个|支|块|根)?)?");
    static List<Directive> conditional(String g){
        var m=SUPPLY.matcher(g);
        if(!m.matches())return List.of();
        var id=item(m.group(1));int n=Integer.parseInt(m.group(3)==null?m.group(2):m.group(3));
        return List.of(Directive.make(id.equals("log")?"gather":"craft",id,n));
    }
    static String item(String id){return switch(id){
        case "粗铁"->"raw_iron";case "粗金"->"raw_gold";case "粗铜"->"raw_copper";case "绿宝石"->"emerald";case "原木","木头"->"log";case "火把"->"torch";case "木板"->"planks";case "铁锭"->"iron_ingot";case "木炭"->"charcoal";
        case "煤炭"->"coal";case "圆石"->"cobblestone";case "钻石"->"diamond";case "木棍"->"stick";case "小麦"->"wheat";default->id;};}
    final String g;final boolean only,noDig,sunset;
    final Map<String,Integer> keep=new TreeMap<>();
    final Map<String,Integer> initial=new TreeMap<>();
    final int range;
    final Set<String> bans=new HashSet<>();
    final Map<String,Integer> targets=new LinkedHashMap<>();
    final int threshold;
    private void ban(String pattern,String... tags){
        if(Pattern.compile("(?:不要|不许|不准|不能|不可以|禁止|不得|别|不)(?:再|去|自动|进行)?(?:"+pattern+")").matcher(g).find())Collections.addAll(bans,tags);
    }
    Intent(Minecraft m,String goal){
        g=digits(goal.replaceAll("\\s",""));
        var supply=SUPPLY.matcher(g);
        threshold=supply.matches()?Integer.parseInt(supply.group(2)):-1;
        if(threshold>=0&&(threshold==0||conditional(g).getFirst().n()<threshold))throw new IllegalStateException("请指定正数，补给目标不能低于触发数量");
        ban("砍|伐木|采木","gather");ban("挖|采矿|开采","mine");ban("破坏|拆","gather","mine","farm","rotation");
        ban("攻击|打怪|战斗|杀|狩猎","hunt","act.defend");ban("睡|过夜","act.sleep");
        ban("喝|饮用","care");ban("吃|进食","act.eat");ban("点火|插火把|放火把","act.torch");
        ban("捡|拾取","pickup");ban("合成|制作","craft");ban("烧制|烧炼|熔炼","fleet","smelt");
        ban("存入|放进箱|存箱","deposit","sortbox","haul");ban("取出|取走|拿走","take","haul");
        ban("交易|购买","trade","earn");ban("收割|收获","farm","rotation");ban("钓鱼","fish");
        ban("移动|走动|走路","ride","walk","waypoint","home","follow","gather","mine","hunt","pickup","find");
        var wants=Pattern.compile("(再|新增|额外|多)?(?:捡起|捡到|捡够|拾取|捡|采集|收集)(?:到|够)?([0-9]{1,3})(?:个|块|根|支)?(原木|木头|木板|火把|铁锭|煤炭|木炭|钻石|圆石|木棍|[a-z_]+)").matcher(g);
        while(wants.find()){
            var key=item(wants.group(3));int n=Integer.parseInt(wants.group(2));
            if(targets.putIfAbsent(key,wants.group(1)==null?n:-n)!=null)throw new IllegalStateException("同一物品有多个数量，请分别下达");
            initial.putIfAbsent(key,Workshop.count(m,key));
        }
        only=g.matches(".*(只捡|仅捡|只拾取|只要捡|只收掉落).*");
        noDig=only||g.matches(".*(不|别|禁止|不要|不得|不准)(砍|采|挖|破坏).*");
        sunset=g.matches(".*(天黑|日落|晚上)前(回|返).*");
        var area=Pattern.compile("(?:半径|范围|附近)?([0-9]{1,2})格(?:内|以内|范围)").matcher(g);
        range=area.find()?Math.min(48,Integer.parseInt(area.group(1))):48;
        var r=Pattern.compile("(?:保留|留足|留下|留)([0-9]{1,3})(?:个|块|根|支)?(原木|木头|木板|火把|铁锭|煤炭|木炭|钻石|圆石|木棍|[a-z_]+)?").matcher(g);
        while(r.find()){
            String k=r.group(2);
            if(k==null){var a=Pattern.compile("(原木|木头|木板|火把|铁锭|煤炭|木炭|钻石|圆石|木棍|[a-z_]+)").matcher(g);
                if(!a.find())throw new IllegalStateException("请说明要保留哪种物品");k=a.group();}
            keep.put(item(k),Integer.parseInt(r.group(1)));
        }
        if(sunset)Atlas.at(m,"家");
    }
    static int reserve(String id){
        int n=Control.cfg.keep.getOrDefault(id,0);
        if(Pilot.job!=null)n=Math.max(n,Pilot.job.rules.keep.getOrDefault(id,0));
        return n;
    }
    boolean allowed(Directive d){
        if(bans.contains(d.op())||bans.contains(d.op()+"."+d.item()))return false;
        if(only&&!Set.of("pickup","home").contains(d.op()))return false;
        if(only&&d.op().equals("pickup")){
            if(!targets.isEmpty())return targets.containsKey(d.item());
            if(g.contains("原木")&&!d.item().equals("log")&&!d.item().endsWith("_log"))return false;
            if(g.contains("火把")&&!d.item().equals("torch"))return false;
        }
        if(d.op().equals("act")&&d.item().equals("sleep")&&g.matches(".*(不睡|别睡|禁止睡|不许睡).*"))return false;
        if(noDig&&Set.of("mine","gather","farm").contains(d.op()))return false;
        if(d.op().equals("home")&&!g.matches(".*(家|回|返).*"))return false;
        return true;
    }
    List<Directive> normalize(Minecraft m,List<Directive> plan){
        var out=new ArrayList<Directive>();
        if(plan==null||plan.isEmpty())throw new IllegalStateException("计划缺少可执行动作");
        for(var d:plan){
            if(!targets.isEmpty()&&d.op().equals("pickup")&&!targets.containsKey(d.item()))throw new IllegalStateException("请核对拾取物品，计划与指令不一致");
            if(Set.of("pickup","gather").contains(d.op())&&targets.containsKey(d.item())){
                int n=targets.get(d.item());
                if(n<0)n=initial.get(d.item())-n;
                d=Directive.make(d.op(),d.item(),n);
            }
            out.add(d);
        }
        if(sunset&&!out.getLast().op().equals("home"))out.add(Directive.make("home","base",1));
        return out;
    }
}
