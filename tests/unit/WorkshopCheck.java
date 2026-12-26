package cn.craftpilot;

import java.util.List;

/** Checks the built-in and data-driven branches against the installed 26.2 client resources. */
public final class WorkshopCheck {
    private static void rejects(Runnable f) {
        try { f.run();throw new AssertionError("accepted invalid workshop request"); }
        catch(IllegalStateException expected){}
    }
    public static void run(){
        for(String id:List.of("planks","oak_planks","crimson_planks","stick","crafting_table","wooden_pickaxe",
            "stone_shovel","copper_axe","iron_hoe","golden_sword","diamond_pickaxe","chest","furnace",
            "torch","minecraft:oak_stairs","spruce_fence","oak_fence_gate","acacia_sign","blackstone_wall",
            "bow","arrow","iron_helmet","iron_chestplate","iron_leggings","iron_boots","flint_and_steel",
            "shield","bucket","blaze_powder","ender_eye","white_carpet","oak_door","oak_trapdoor")){
            assert Workshop.supports(id):id;
            new Workshop(id,1);
        }
        for(String id:List.of("","minecraft:","../x","user:oak_fence","invented_wood_stairs","tnt","bedrock","command_block")){
            assert !Workshop.supports(id):id;
            rejects(()->new Workshop(id,1));
        }
        for(int n:List.of(-1,0,257))rejects(()->new Workshop("stick",n));
        for(int n:List.of(-1,0,10))rejects(()->Workshop.equip("stick",n));
        Workshop.equip("oak_log",1);
        Workshop.equip("wooden_pickaxe",9);
        System.out.println("PASS: workshop recipes, game resource patterns, item and slot validation");
    }
    public static void main(String[] args){run();}
}
