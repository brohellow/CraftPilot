package cn.craftpilot;

import com.google.gson.*;
import java.io.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;

/** A request has one owner, one endpoint, one deadline. No retries or speculative parallel requests. */
final class ModelTransport {
    private static final Gson JSON=new Gson();
    private static volatile String last="";
    static String last(){return last;}
    private static final class Call extends CompletableFuture<String> {
        final long start=System.nanoTime();
        volatile long headers=-1,first=-1;
        volatile InputStream stream;
        final int attempt;
        volatile int thinking,received;
        volatile String failure="",finish="";
        int inputTokens=-1,outputTokens=-1;
        Call(int n){attempt=n;}
        long elapsed(){return (System.nanoTime()-start)/1_000_000;}
        String status(){return (attempt>0?"同模型重试 "+attempt+" · ":"")+(headers<0?"等待响应":first<0?(thinking>0?"模型推理中":"等待正文"):"接收内容")+" "+elapsed()/1000+" 秒";}
    }
    static String status(CompletableFuture<?> request){
        return request instanceof Call c&&!c.isDone()?c.status():"";
    }
    static CompletableFuture<String> request(HttpClient http,HttpRequest req,String model,int bytes,boolean ollama,int deadline,String kind,int attempt,int cap){
        var call=new Call(attempt);
        var worker=Thread.ofVirtual().name("CraftPilot-model").unstarted(()->{
            boolean streamed=false;
            int httpCode=0;
            try{
                var response=http.send(req,HttpResponse.BodyHandlers.ofInputStream());
                call.headers=call.elapsed();httpCode=response.statusCode();
                call.stream=response.body();
                try(var reader=new BufferedReader(new InputStreamReader(call.stream,StandardCharsets.UTF_8))){
                    if(call.isDone())return;
                    if(httpCode!=200)throw new IllegalStateException("HTTP "+httpCode);
                    var type=response.headers().firstValue("Content-Type").orElse("");
                    streamed=type.toLowerCase(Locale.ROOT).contains("text/event-stream");
                    String content;
                    if(streamed)content=events(reader,call);
                    else{
                        StringBuilder body=new StringBuilder();
                        char[] buf=new char[4096];int n;
                        while((n=reader.read(buf))!=-1){
                            if(body.length()+n>2_000_000)throw new IllegalStateException("size");
                            body.append(buf,0,n);
                        }
                        if(body.toString().stripLeading().startsWith("data:")){
                            streamed=true;content=events(new BufferedReader(new StringReader(body.toString())),call);
                        }else{
                            if(body.toString().isBlank())throw new IllegalStateException("empty");
                            var responseJson=parse(body.toString());usage(responseJson,call);
                            if(responseJson.has("error"))throw new IllegalStateException("stream_error");
                            var choice=ollama?responseJson:responseJson.getAsJsonArray("choices").get(0).getAsJsonObject();
                            content=text(choice.getAsJsonObject("message"),call,false);
                            checkFinish(choice,call,ollama?"done_reason":"finish_reason");
                            if(ollama&&responseJson.has("done")&&!responseJson.get("done").getAsBoolean())throw new IllegalStateException("short");
                        }
                    }
                    content=content.strip().replaceFirst("(?i)^\\x60{3}(?:json)?\\s*","").replaceFirst("\\s*\\x60{3}$","").strip();
                    if(content.isEmpty())throw new IllegalStateException("empty");
                    parse(content);
                    call.complete(content);
                }
            }catch(Exception failure){if(!call.isDone()){call.failure=reason(failure);call.completeExceptionally(failure);}}
            finally{
                call.stream=null;long ms=call.elapsed();
                String state=call.isCancelled()?"取消":call.isCompletedExceptionally()?"失败":"完成";
                last=state+" "+ms+"ms  ·  响应 "+(call.headers<0?"—":call.headers+"ms")+"  ·  首字 "+(call.first<0?"—":call.first+"ms");
                var metrics=new LinkedHashMap<String,Object>();
                metrics.put("time",Instant.now().toString());metrics.put("model",model);metrics.put("status",state);
                metrics.put("http",httpCode);metrics.put("stream",streamed);metrics.put("requestBytes",bytes);
                metrics.put("headersMs",call.headers);metrics.put("firstTextMs",call.first);metrics.put("totalMs",ms);
                metrics.put("outputChars",call.received);metrics.put("reasonChars",call.thinking);
                metrics.put("finish",call.finish);metrics.put("error",call.isCancelled()?"cancel":call.failure);
                metrics.put("maxTokens",cap);metrics.put("attempt",attempt);
                metrics.put("inputTokens",call.inputTokens);metrics.put("outputTokens",call.outputTokens);metrics.put("kind",kind);
                metrics.put("version",Control.VERSION);
                Journal.append(Journal.HOME.resolve("records").resolve("latency.jsonl"),JSON.toJson(metrics));
            }
        });
        call.orTimeout(deadline,TimeUnit.SECONDS).whenComplete((value,error)->{
            if(error!=null&&Thread.currentThread()!=worker){
                call.failure=reason(error);worker.interrupt();var stream=call.stream;
                if(stream!=null)Thread.startVirtualThread(()->{try{stream.close();}catch(IOException ignored){}});
            }
        });
        worker.start();return call;
    }
    static String reason(Throwable t){
        while((t instanceof CompletionException||t instanceof ExecutionException)&&t.getCause()!=null)t=t.getCause();
        if(t instanceof CancellationException||t instanceof InterruptedException)return "cancel";
        if(t instanceof TimeoutException||t instanceof HttpTimeoutException)return "timeout";
        if(t instanceof javax.net.ssl.SSLException)return "tls";
        if(t instanceof IOException)return "io";
        String msg=Objects.toString(t.getMessage(),"");
        if(msg.matches("HTTP [0-9]{3}")||Set.of("short","length","filter","unsupported","format","empty","size","missing","stream_error","invalid_json").contains(msg))return msg;
        return "format";
    }
    static boolean retry(Throwable t){
        return switch(reason(t)){
            case "length","short","empty","invalid_json","stream_error","timeout","io","HTTP 502","HTTP 503","HTTP 504"->true;
            default->false;
        };
    }
    private static JsonObject parse(String text){
        try{
            var reader=new com.google.gson.stream.JsonReader(new StringReader(text));
            reader.setStrictness(Strictness.STRICT);
            var json=JsonParser.parseReader(reader);
            if(reader.peek()!=com.google.gson.stream.JsonToken.END_DOCUMENT||!json.isJsonObject())throw new IOException();
            return json.getAsJsonObject();
        }catch(Exception e){throw new IllegalStateException("invalid_json");}
    }
    private static void usage(JsonObject o,Call c){
        try{
            if(o.has("usage")&&o.get("usage").isJsonObject()){
                var u=o.getAsJsonObject("usage");
                if(u.has("prompt_tokens"))c.inputTokens=u.get("prompt_tokens").getAsInt();
                if(u.has("completion_tokens"))c.outputTokens=u.get("completion_tokens").getAsInt();
            }
            if(o.has("eval_count"))c.outputTokens=o.get("eval_count").getAsInt();
            if(o.has("prompt_eval_count"))c.inputTokens=o.get("prompt_eval_count").getAsInt();
        }catch(RuntimeException ignored){}
    }
    private static void checkFinish(JsonObject choice,Call call,String key){
        var v=choice.get(key);if(v==null||v.isJsonNull())return;
        String s=v.getAsString().toLowerCase(Locale.ROOT);
        if(s.isEmpty())return;
        call.finish=switch(s){
            case "stop","end_turn","eos","eos_token","completed"->"stop";
            case "max_tokens","length","max_output_tokens","max_new_tokens","limit"->"length";
            case "content_filter","safety","blocked"->"filter";
            default->"unsupported";
        };
        if(!call.finish.equals("stop"))throw new IllegalStateException(call.finish);
    }
    private static String text(JsonObject obj,Call call,boolean stream){
        if(obj==null)return "";
        for(String key:List.of("reasoning_content","reasoning","thinking")){
            var r=obj.get(key);if(r!=null&&r.isJsonPrimitive())call.thinking+=r.getAsString().length();
        }
        var value=obj.get("content");String text="";
        if(value!=null&&value.isJsonPrimitive())text=value.getAsString();
        else if(value!=null&&value.isJsonArray()){
            var b=new StringBuilder();
            for(var chunk:value.getAsJsonArray())if(chunk.isJsonObject()){
                var part=chunk.getAsJsonObject();
                if(part.has("text")&&part.get("text").isJsonPrimitive()&&(!part.has("type")||Set.of("text","output_text").contains(part.get("type").getAsString())))b.append(part.get("text").getAsString());
            }
            text=b.toString();
        }
        if(stream&&!text.isBlank()&&call.first<0)call.first=call.elapsed();
        call.received+=text.length();if(call.received>100000)throw new IllegalStateException("size");
        return text;
    }
    private static String events(BufferedReader reader,Call call)throws IOException{
        var reply=new StringBuilder();String line;int bytes=0;
        while((line=reader.readLine())!=null){
            if(call.isDone())throw new CancellationException();
            if((bytes+=line.length())>4_000_000)throw new IllegalStateException("size");
            if(!line.startsWith("data:"))continue;
            String chunk=line.substring(5).strip();
            if(chunk.equals("[DONE]")){if(call.finish.isEmpty())call.finish="done";return reply.toString();}
            if(chunk.isEmpty())continue;
            JsonObject part=parse(chunk);usage(part,call);
            if(part.has("error"))throw new IllegalStateException("stream_error");
            var choices=part.getAsJsonArray("choices");if(choices==null||choices.isEmpty())continue;
            var choice=choices.get(0).getAsJsonObject();
            if(choice.has("delta")&&choice.get("delta").isJsonObject())reply.append(text(choice.getAsJsonObject("delta"),call,true));
            else if(choice.has("message")&&choice.get("message").isJsonObject()&&reply.isEmpty())reply.append(text(choice.getAsJsonObject("message"),call,true));
            checkFinish(choice,call,"finish_reason");
            if(call.finish.equals("stop"))return reply.toString();
        }
        throw new IllegalStateException("short");
    }
}
