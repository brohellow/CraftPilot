package cn.craftpilot;

import java.util.*;
import net.minecraft.client.Minecraft;

/** Re-evaluate actual inventory after every completed operation, including on resume. */
final class Supply implements RunStep {
    private static final Map<String,String> NAMES=Map.of(
        "wooden_pickaxe","木镐","wooden_axe","木斧","wooden_sword","木剑",
        "stone_pickaxe","石镐","stone_axe","石斧","stone_sword","石剑",
        "crafting_table","工作台","chest","箱子","furnace","熔炉");
    static boolean allowed(String goal,Directive d){
        return d.op().equals("craft") && d.n()==1 && NAMES.containsKey(d.item())
            && (Directive.fromScratch(goal)||d.item().endsWith("_axe")&&goal.strip().matches("(?:帮我|给我)?(?:做|制作|合成|造)(?:一把|1把|一个|1个)?(?:木斧|石斧)[。！!]?")) && (goal.contains(NAMES.get(d.item())) ||
                goal.toLowerCase(Locale.ROOT).contains(d.item().replace('_',' ')));
    }
    record Stock(int logs,int boards,int sticks,int stone,boolean table,boolean pick){}
    record Need(int logs,int stone,boolean pick){}
    static Need need(String target,Stock bag){
        int stone=switch(target){
            case "stone_pickaxe","stone_axe" -> 3;
            case "stone_sword" -> 2;
            case "furnace" -> 8;
            default -> 0;
        };
        boolean pick=stone>bag.stone && !bag.pick;
        int sticks=(target.endsWith("_sword")?1:target.endsWith("_axe")||target.endsWith("_pickaxe")?2:0)+(pick?2:0);
        int boards=switch(target){
            case "wooden_pickaxe","wooden_axe" -> 3;
            case "wooden_sword" -> 2;
            case "chest" -> 8;
            case "crafting_table" -> 4;
            default -> 0;
        };
        if(!bag.table&&!target.equals("crafting_table"))boards+=4;
        if(pick)boards+=3;
        if(sticks>bag.sticks)boards+=2;
        return new Need((Math.max(0,boards-bag.boards)+3)/4,stone,pick);
    }

    private final String target;
    private RunStep step;
    private String label="核算材料";
    private int rounds,delay;
    private boolean checkedReturn;
    Supply(String target){this.target=target;}
    public String status(){return label+(step==null?"":" · "+step.status());}
    public boolean mining(){return step!=null&&step.mining();}
    public boolean ownsScreen(Minecraft m){return step!=null&&step.ownsScreen(m);}
    public void cancel(Minecraft m){if(step!=null)step.cancel(m);step=null;}
    public boolean tick(Minecraft m){
        if(delay-->0)return false;
        if(step!=null){
            if(step.tick(m)){step=null;delay=5;label="复核背包与附近工作台";}
            return false;
        }
        if(!checkedReturn){
            checkedReturn=true;
            step=Quarry.supplyReturn(m);
            if(step!=null){label="先沿上次矿道返回";return false;}
        }
        if(Workshop.count(m,target)>0){label="已备好"+NAMES.get(target);return true;}
        if(m.player.isCreative())throw new IllegalStateException("从零制作需要生存模式");
        if(++rounds>12)throw new IllegalStateException("多次补料仍不足，请检查背包与工作台");
        Stock bag=new Stock(Workshop.usable(m,"log"),Workshop.usable(m,"planks"),Workshop.usable(m,"stick"),
            Workshop.usable(m,"stone_material"),Workshop.nearTable(m)||Workshop.usable(m,"crafting_table")>0,Quarry.hasPick(m));
        Need need=need(target,bag);
        if(bag.logs<need.logs){
            label="还缺 "+(need.logs-bag.logs)+" 块原木";
            step=new Gather(Workshop.count(m,"log")+need.logs-bag.logs,true);
        }else if(need.pick){
            if(Workshop.count(m,"wooden_pickaxe")>0)throw new IllegalStateException("需要一把未命名、未附魔的普通镐");
            label="先制作采石用的木镐";
            step=new Workshop("wooden_pickaxe",1);
        }else if(bag.stone<need.stone){
            label="还缺 "+(need.stone-bag.stone)+" 块石料";
            step=Quarry.supply(Workshop.count(m,"stone_material")+need.stone-bag.stone);
        }else{
            label="材料齐全，制作"+NAMES.get(target);
            step=new Workshop(target,1);
        }
        return false;
    }
}
