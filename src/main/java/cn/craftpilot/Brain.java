package cn.craftpilot;

import com.google.gson.*;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;

record Brain(String endpoint,String model, String keyEnv, int maxSteps,boolean compatible) {
    Brain(String endpoint,String model,String keyEnv,int maxSteps){this(endpoint,model,keyEnv,maxSteps,false);}
    Brain compatibility(boolean value){return new Brain(endpoint,model,keyEnv,maxSteps,value);}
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
    static final String ENV="CRAFTPILOT_API_KEY", SESSION="SESSION";
    static final Brain DEFAULT=new Brain("http://127.0.0.1:11434/api/chat","qwen3:8b",ENV,16);
    // Never serialize credentials, and never reuse a pasted key with another URL.
    private static String keyUrl="",sessionKey="";
    static void useKey(String url,String secret){keyUrl=url;sessionKey=secret;}
    String session(){return keyUrl.equals(endpoint)?sessionKey:"";}
    boolean loopback(){
        try{return Set.of("127.0.0.1","localhost","[::1]").contains(URI.create(endpoint).getHost());}
        catch(Exception invalid){return false;}
    }
    private String key(){
        if(SESSION.equals(keyEnv))return session();
        return ENV.equals(keyEnv)&&endpoint.startsWith("https://")?Objects.toString(System.getenv(ENV),"").strip():"";
    }
    boolean ready(){return loopback()||!key().isBlank();}
    static String chatUrl(String url){
        String address=url.strip().replaceFirst("/+$","");
        URI u=URI.create(address);
        if(u.getHost()==null||u.getRawUserInfo()!=null||u.getRawQuery()!=null||u.getRawFragment()!=null
            ||u.getPort()>65535||u.getPort()==0||!u.normalize().equals(u)
            ||!("https".equals(u.getScheme())||"http".equals(u.getScheme())&&Set.of("127.0.0.1","localhost","[::1]").contains(u.getHost())))
            throw new IllegalArgumentException("endpoint");
        if(u.getRawPath().endsWith("/api/tags"))address=address.substring(0,address.length()-4)+"chat";
        else if(u.getRawPath().endsWith("/models"))address=address.substring(0,address.length()-6)+"chat/completions";
        if(!u.getRawPath().endsWith("/api/chat")&&!u.getRawPath().endsWith("/chat/completions")
                &&!u.getRawPath().endsWith("/api/tags")&&!u.getRawPath().endsWith("/models"))
            address+=u.getPath().isEmpty()?"/v1/chat/completions":"/chat/completions";
        return address;
    }
    static final int MODEL_LENGTH=256;
    static boolean validModel(String model){
        return model!=null&&!model.isBlank()&&model.length()<=MODEL_LENGTH
            &&model.codePoints().noneMatch(c->Character.isISOControl(c)||Character.getType(c)==Character.FORMAT||c=='§');
    }
    static Brain config(String url,String model,String env,int steps){
        String address=chatUrl(url);
        if(!validModel(model)
            ||steps<1||steps>40||!Set.of(ENV,SESSION).contains(env))throw new IllegalArgumentException("config");
        return new Brain(address,model.strip(),env,steps);
    }
    static Brain load(Path file) throws Exception {
        if(!Files.exists(file)){
            Files.createDirectories(file.getParent());
            Files.writeString(file,JSON.toJson(DEFAULT),StandardOpenOption.CREATE_NEW);
        }
        Brain b=JSON.fromJson(Files.readString(file),Brain.class);
        return config(b.endpoint,b.model,b.keyEnv,b.maxSteps).compatibility(b.compatible);
    }
    void save(Path file) throws java.io.IOException{
        Files.createDirectories(file.getParent());
        Path tmp=Files.createTempFile(file.getParent(),"model-",".tmp");
        try{
            Files.writeString(tmp,new GsonBuilder().setPrettyPrinting().create().toJson(this));
            try{Files.move(tmp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}
            catch(AtomicMoveNotSupportedException e){Files.move(tmp,file,StandardCopyOption.REPLACE_EXISTING);}
        }finally{Files.deleteIfExists(tmp);}
    }
    static String problem(Throwable ex){
        while(ex instanceof CompletionException||ex instanceof ExecutionException)ex=ex.getCause();
        if(ex instanceof CancellationException||ex instanceof InterruptedException)return "模型请求已取消";
        if(ex instanceof TimeoutException||ex instanceof HttpTimeoutException)return "模型等待超时";
        if(ex instanceof javax.net.ssl.SSLException)return "HTTPS 证书或握手失败";
        if(ex instanceof java.io.IOException)return "无法连接模型，请检查服务与 URL";
        String code=Objects.toString(ex.getMessage(),"");
        return switch(code){
            case "missing" -> "请在模型设置中填写 API Key";
            case "HTTP 401","HTTP 403" -> "密钥或访问权限无效 · "+code;
            case "HTTP 404" -> "请检查接口地址和模型名 · 404";
            case "length" -> "上游达到输出上限，未执行残缺动作";
            case "short","incomplete" -> "响应流提前断开，未执行残缺动作";
            case "empty" -> "上游没有返回正文";
            case "invalid_json" -> "未收到完整的 JSON 对象";
            case "stream_error" -> "上游响应中途报错";
            case "filter" -> "上游拦截了输出";
            case "unsupported" -> "上游返回了非对话结束状态";
            case "size" -> "上游响应超出读取上限";
            case "HTTP 400","HTTP 422" -> "接口不接受请求格式，可尝试兼容模式";
            case "HTTP 429" -> "调用过快或额度不足 · 429";
            default -> code.matches("HTTP [0-9]{3}")?"模型服务返回 "+code:"模型返回格式不匹配";
        };
    }
    CompletableFuture<Action> next(String goal,JsonObject state,List<String> history){return next(goal,state,history,0);}
    CompletableFuture<Action> next(String goal,JsonObject state,List<String> history,int attempt) {
        String input=JSON.toJson(Map.of("goal",goal,"observation",state,"history",history.subList(Math.max(0,history.size()-6),history.size())));
        var raw=ask(PROMPT,input,96,"动作",attempt);
        var parsed=raw.thenApply(Action::parse);
        parsed.whenComplete((a,error)->{if(parsed.isCancelled())raw.cancel(true);});
        return parsed;
    }
    CompletableFuture<String> ask(String prompt,String input,int limit){
        return ask(prompt,input,limit,limit==1800?"建筑":limit==600?"规划":"动作");
    }
    CompletableFuture<String> ask(String prompt,String input,int limit,String kind){
        return ask(prompt,input,limit,kind,0);
    }
    CompletableFuture<String> ask(String prompt,String input,int limit,String kind,int attempt){
        return send(prompt,input,limit,key(),kind,attempt);
    }
    static CompletableFuture<List<String>> models(String url,String env,String draft){
        String endpoint=chatUrl(url);
        // Discovery precedes selection. Never use the previously selected chat model here.
        Brain connection=new Brain(endpoint,"",env,1);
        String secret=SESSION.equals(env)?draft:connection.key();
        if(!connection.validKey(secret))return CompletableFuture.failedFuture(new IllegalStateException("missing"));
        return ModelCatalog.fetch(HTTP,endpoint,secret);
    }
    private boolean validKey(String value){
        return value.isEmpty()?loopback():endpoint.startsWith("https://")&&value.matches("[!-~]{1,4096}");
    }
    CompletableFuture<String> probe(String draft){
        return send("Output only this JSON object: {\"goal\":\"progress\"}","Connection test",96,
            SESSION.equals(keyEnv)?draft:key(),"连通验证",0).orTimeout(90,TimeUnit.SECONDS);
    }
    private CompletableFuture<String> send(String prompt,String input,int limit,String key,String kind,int attempt){
        if(!validKey(key))
            return CompletableFuture.failedFuture(new IllegalArgumentException("missing"));
        boolean ollama=endpoint.endsWith("/api/chat");
        var data=new LinkedHashMap<String,Object>();
        data.put("model",model);
        boolean streaming=!ollama&&!compatible&&attempt==0;
        int cap=ollama?Math.max(limit,512):Math.max(4096,limit*4);
        if(attempt>0)cap=Math.min(16384,cap*2);
        if(!ollama&&(compatible||attempt>=2))cap=0;
        data.put("stream",streaming);
        if(!ollama&&cap>0)data.put("max_tokens",cap);
        if(attempt>0)prompt+="\n上次回答未完整送达。重新给出最短的单个完整 JSON 对象，不加解释或代码围栏。";
        if(ollama) {
            data.put("think",false);
            if(kind.equals("生存")||kind.equals("验收"))data.put("keep_alive","10m");
            data.put("options",Map.of("temperature",0,"num_predict",cap));
            data.put("format","json");
            if(!compatible&&(kind.equals("验收")||kind.equals("生存"))){
                var choices=JsonParser.parseString(input).getAsJsonObject().get("choices");
                var ids=new LinkedHashSet<String>();
                if(choices.isJsonObject())ids.addAll(choices.getAsJsonObject().keySet());
                else for(var v:choices.getAsJsonArray())ids.add(v.getAsString());
                if(ids.isEmpty())return CompletableFuture.failedFuture(new IllegalStateException("没有可选动作"));
                var props=new LinkedHashMap<String,Object>();
                props.put("goal",Map.of("type","string","enum",ids));
                if(kind.equals("生存")&&attempt==0)props.put("then",Map.of("type","array","items",Map.of("type","string","enum",RunAdvisor.preparation()),"maxItems",2));
                data.put("format",Map.of("type","object","properties",props,"required",List.of("goal"),"additionalProperties",false));
            }
        }
        data.put("messages",List.of(
            Map.of("role","system","content",prompt),Map.of("role","user","content",input)));
        String body=JSON.toJson(data);
        int deadline=kind.equals("建筑")?Math.max(120,Control.cfg.deadline):Control.cfg.deadline;
        var req=HttpRequest.newBuilder(URI.create(endpoint)).timeout(Duration.ofSeconds(deadline))
            .header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(body));
        if(!key.isBlank())req.header("Authorization","Bearer "+key);
        return ModelTransport.request(HTTP,req.build(),model,body.getBytes(StandardCharsets.UTF_8).length,ollama,deadline,kind,attempt,cap);
    }
}
