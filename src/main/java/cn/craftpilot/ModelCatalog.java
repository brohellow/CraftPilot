package cn.craftpilot;

import com.google.gson.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;

/** Read-only discovery on the configured host. Never follow provider-supplied links. */
final class ModelCatalog {
    static String listUrl(String endpoint){
        String suffix=endpoint.endsWith("/api/chat")?"/api/chat":"/chat/completions";
        if(!endpoint.endsWith(suffix))throw new IllegalArgumentException("endpoint");
        return endpoint.substring(0,endpoint.length()-suffix.length())+(suffix.equals("/api/chat")?"/api/tags":"/models");
    }
    static CompletableFuture<List<String>> fetch(HttpClient client,String endpoint,String secret){
        var result=new CompletableFuture<List<String>>();
        var worker=Thread.ofVirtual().name("CraftPilot-models").unstarted(()->{
            try{
                String base=listUrl(endpoint),url=base;
                var seen=new HashSet<String>();
                var ids=new TreeSet<String>(String.CASE_INSENSITIVE_ORDER.thenComparing(Comparator.naturalOrder()));
                while(!result.isDone()){
                    var req=HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(12))
                        .header("Accept","application/json").GET();
                    if(!secret.isEmpty())req.header("Authorization","Bearer "+secret);
                    var r=client.send(req.build(),HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                    if(r.statusCode()!=200)throw new IllegalStateException("HTTP "+r.statusCode());
                    if(r.body().length()>8_000_000)throw new IllegalStateException("size");
                    var root=JsonParser.parseString(r.body());
                    String cursor=readPage(root,ids,secret);
                    if(cursor==null){result.complete(List.copyOf(ids));return;}
                    if(seen.size()>=32||!seen.add(cursor))throw new IllegalStateException("pages");
                    url=base+"?after="+URLEncoder.encode(cursor,StandardCharsets.UTF_8);
                }
            }catch(Exception ex){result.completeExceptionally(ex);}
        });
        result.orTimeout(25,TimeUnit.SECONDS).whenComplete((v,error)->{
            if(error!=null&&Thread.currentThread()!=worker)worker.interrupt();
        });
        worker.start();
        return result;
    }
    static String readPage(JsonElement root,Set<String> ids,String secret){
        JsonObject obj=root.isJsonObject()?root.getAsJsonObject():new JsonObject();
        JsonElement rows=root.isJsonArray()?root:obj.has("data")?obj.get("data"):obj.get("models");
        if(rows==null||!rows.isJsonArray())throw new IllegalStateException("format");
        for(var row:rows.getAsJsonArray()){
            String id=string(row);
            if(row.isJsonObject()){
                var item=row.getAsJsonObject();
                for(String field:List.of("id","model","name")){
                    id=string(item.get(field));if(!id.isBlank())break;
                }
            }
            if(Brain.validModel(id)&&(secret.isEmpty()||!id.contains(secret)))ids.add(id);
        }
        if(!obj.has("has_more")||!obj.get("has_more").getAsBoolean())return null;
        String last=string(obj.get("last_id"));
        if(!Brain.validModel(last)||!secret.isEmpty()&&last.contains(secret))throw new IllegalStateException("pages");
        return last;
    }
    private static String string(JsonElement value){
        return value!=null&&value.isJsonPrimitive()&&value.getAsJsonPrimitive().isString()?value.getAsString().strip():"";
    }
    static String problem(Throwable error){
        while(error instanceof CompletionException&&error.getCause()!=null)error=error.getCause();
        return switch(Objects.toString(error.getMessage(),"")){
            case "HTTP 401"->"Key 验证失败，请重新粘贴或检查地址";
            case "HTTP 403"->"无列表权限，可手填模型 ID 验证";
            case "HTTP 404","HTTP 405","HTTP 501"->"未找到模型列表，可手填 ID 验证";
            case "pages","size"->"模型列表过大或分页异常，可手填 ID";
            case "format"->"无法识别模型列表，可手填 ID 验证";
            default->Brain.problem(error);
        };
    }
}
