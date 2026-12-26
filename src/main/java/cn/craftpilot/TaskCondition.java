package cn.craftpilot;
import java.util.*;
import java.util.regex.Pattern;
import net.minecraft.client.Minecraft;

record TaskCondition(String metric,String op,int value,List<Directive> steps){
    private static final Pattern RULE=Pattern.compile("(?:如果|当)(生命|血量|饥饿值|饱食度|亮度|火把|原木|圆石|木棍|木板|煤炭|铁锭|钻石|[a-z_]{1,40})(至少|不低于|至多|不超过|高于|大于|低于|少于|等于|不足)([0-9]{1,3})(?:点|个|支|根|块)?(?:时)?[，,]?(?:就|则)(.+)");
    static TaskCondition parse(String g){
        if(!g.startsWith("如果")&&!g.startsWith("当"))return null;
        var r=RULE.matcher(g);
        if(!r.matches())return null;
        String action=r.group(4);
        if(action.startsWith("如果")||action.startsWith("当")||action.startsWith("订单")||action.startsWith("批量制作"))return null;
        var steps=Directive.local(action);
        if(steps.isEmpty()||steps.size()>8||steps.stream().anyMatch(d->!Set.of("sort","craft","pickup","equip","milk","shear","home","act").contains(d.op())||d.op().equals("act")&&!Set.of("torch","eat").contains(d.item())))return null;
        return new TaskCondition(Intent.item(r.group(1)),r.group(2),Integer.parseInt(r.group(3)),List.copyOf(steps));
    }
    boolean test(Minecraft m){
        double have=switch(metric){
            case "生命","血量"->m.player.getHealth();
            case "饥饿值","饱食度"->m.player.getFoodData().getFoodLevel();
            case "亮度"->m.level.getMaxLocalRawBrightness(m.player.blockPosition());
            default->Workshop.count(m,metric);
        };
        return switch(op){
            case "至少","不低于"->have>=value;
            case "至多","不超过"->have<=value;
            case "高于","大于"->have>value;
            case "低于","少于","不足"->have<value;
            default->have==value;
        };
    }
}
