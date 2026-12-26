package cn.craftpilot;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import com.google.gson.*;
import net.minecraft.core.registries.BuiltInRegistries;

/** Index vanilla resources once. Keep the full book off the inference path. */
final class RecipeLibrary {
    private static final CompletableFuture<Map<String,List<JsonObject>>> book=CompletableFuture.supplyAsync(RecipeLibrary::read);
    static void warm(){}
    private static Map<String,List<JsonObject>> read(){
        var byOutput=new HashMap<String,List<JsonObject>>();
        int count=0,bad=0;
        try(var paths=new BufferedReader(new InputStreamReader(Objects.requireNonNull(RecipeLibrary.class.getResourceAsStream("/craftpilot-recipe-paths.txt")),StandardCharsets.UTF_8))){
            for(String path;(path=paths.readLine())!=null;){
                try(var in=RecipeLibrary.class.getResourceAsStream("/"+path)){
                    if(in==null){bad++;continue;}
                    var json=JsonParser.parseReader(new InputStreamReader(in,StandardCharsets.UTF_8)).getAsJsonObject();
                    String name=path.substring("data/minecraft/recipe/".length(),path.length()-5);
                    var result=json.get("result");
                    String id=result!=null&&result.isJsonObject()&&result.getAsJsonObject().has("id")?
                        result.getAsJsonObject().get("id").getAsString().replace("minecraft:",""):name;
                    var recipes=byOutput.computeIfAbsent(id,k->new ArrayList<>());
                    if(name.equals(id))recipes.add(0,json);else recipes.add(json);
                    count++;
                }catch(Exception ignored){bad++;}
            }
        }catch(Exception e){System.err.println("CraftPilot recipe index: "+e);}
        System.out.println("CraftPilot recipes loaded="+count+" errors="+bad+" groups="+byOutput.size());
        return Map.copyOf(byOutput);
    }
    static String hint(String id){
        var recipes=book.getNow(Map.of()).get(id);
        if(recipes==null)return "";
        var r=recipes.getFirst();
        var info=new LinkedHashMap<String,String>();
        for(String field:List.of("type","pattern","key","ingredients","ingredient","base","addition","template","result"))
            if(r.has(field))info.put(field,r.get(field).toString().replace("minecraft:",""));
        String text=info.toString();
        return text.length()<=480?text:"";
    }
    static String resolve(String name){
        if(name.matches("[a-z0-9_]+"))return name;
        String found=null;
        for(var item:BuiltInRegistries.ITEM){
            var id=BuiltInRegistries.ITEM.getKey(item);
            if(!id.getNamespace().equals("minecraft")||!item.getDefaultInstance().getHoverName().getString().equals(name))continue;
            if(found!=null)return null;
            found=id.getPath();
        }
        return found;
    }
    static Map<String,String> relevant(Set<String> choices){
        var result=new LinkedHashMap<String,String>();
        for(String id:List.of("stone_axe","wooden_axe","wooden_pickaxe","stone_pickaxe","furnace","torch","iron_pickaxe","shield")){
            if(!choices.contains(id))continue;
            String text=hint(id);
            if(!text.isEmpty())result.put(id,text);
            if(result.size()==2)break;
        }
        return result;
    }
}