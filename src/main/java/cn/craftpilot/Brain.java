package cn.craftpilot;

import com.google.gson.*;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;

record Brain(String endpoint,String model, String keyEnv, int maxSteps) {
    private static final Gson JSON=new Gson();
    private static final HttpClient HTTP=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(6))
        .followRedirects(HttpClient.Redirect.NEVER).build();
    private static final String PROMPT="""
        You control a Minecraft player. Output exactly ONE JSON object, no markdown or commentary.
        Use observation and action history to reach the user goal. Coordinates are relative to current
        feet block, +x east, +z south, +y up. yaw 0 south, 90 west, -90 east, 180 north.
        Local map rows go north to south, columns west to east. Each index is a block palette ID. A uniform layer uses a single number.
        Allowed: {"op":"forward","ticks":6} or back/left/right/wait (1..30 ticks, 20/s),
        {"op":"turn","yaw":90,"pitch":0} relative yaw -180..180, absolute pitch -90..90 positive down,
        {"op":"slot","slot":1} hotbar 1..9, {"op":"jump"}, {"op":"place","x":1,"y":0,"z":0}
        places held block against a visible face in reach; x,z -4..4, y -1..4.
        {"op":"hut"} builds a 5x5 flat roof hut around current feet with north doorway, requires
        55 full blocks of one material in hotbar or creative, flat clear terrain. Only use for an explicit house request.
        {"op":"mine","x":1,"y":0,"z":0} only for targets in mineable when miningAllowed is true.
        mineable lists [x,y,z,block]. Each action uses the CURRENT position. If an action failed try another.
        {"op":"done"} on success, {"op":"stop"} if impossible. Avoid hazards, don't loop. No other commands.
        """;
    static Brain load(Path file) throws Exception {
        if(!Files.exists(file)){
            Files.createDirectories(file.getParent());
            Files.writeString(file,new GsonBuilder().setPrettyPrinting().create().toJson(new Brain(
                "http://127.0.0.1:11434/api/chat","qwen3:8b","CRAFTPILOT_API_KEY",16)),StandardOpenOption.CREATE_NEW);
        }
        Brain b=JSON.fromJson(Files.readString(file),Brain.class);
        URI u=URI.create(b.endpoint);
        if(u.getHost()==null || u.getUserInfo()!=null || u.getQuery()!=null ||
            !("https".equals(u.getScheme()) || ("http".equals(u.getScheme()) &&
            Set.of("127.0.0.1","localhost","[::1]").contains(u.getHost()))))throw new IllegalArgumentException("endpoint");
        if(b.model.isBlank() || b.maxSteps<1 || b.maxSteps>40 || !"CRAFTPILOT_API_KEY".equals(b.keyEnv))throw new IllegalArgumentException("config");
        return b;
    }
    CompletableFuture<Action> next(String goal,JsonObject state,List<String> history) {
        String input=JSON.toJson(Map.of("goal",goal,"observation",state,"history",history.subList(Math.max(0,history.size()-6),history.size())));
        return ask(PROMPT,input,96).thenApply(Action::parse);
    }
    CompletableFuture<String> ask(String prompt,String input,int limit){
        boolean ollama=endpoint.endsWith("/api/chat");
        var data=new LinkedHashMap<String,Object>();
        data.put("model",model);
        data.put("stream",false);
        if(ollama) {
            data.put("think",false);
            data.put("options",Map.of("temperature",0,"num_predict",limit));
            data.put("format","json");
        }
        data.put("messages",List.of(
            Map.of("role","system","content",prompt),Map.of("role","user","content",input)));
        String body=JSON.toJson(data);
        var req=HttpRequest.newBuilder(URI.create(endpoint)).timeout(Duration.ofSeconds(limit>96?180:60))
            .header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(body));
        String key=System.getenv(keyEnv);
        if(key!=null && !key.isBlank() && endpoint.startsWith("https://"))req.header("Authorization","Bearer "+key);
        return HTTP.sendAsync(req.build(),HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)).thenApply(r->{
            if(r.statusCode()!=200)throw new IllegalStateException("HTTP "+r.statusCode());
            JsonObject response=JsonParser.parseString(r.body()).getAsJsonObject();
            JsonObject message=(ollama ? response : response.getAsJsonArray("choices").get(0).getAsJsonObject()).getAsJsonObject("message");
            String content=message.get("content").getAsString().strip();
            return (content.replaceFirst("^```(?:json)?\\s*","").replaceFirst("\\s*```$",""));
        });
    }
}
