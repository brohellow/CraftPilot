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
        long elapsed(){return (System.nanoTime()-start)/1_000_000;}
        String status(){return (headers<0?"等待响应":first<0?"等待正文":"接收内容")+" "+elapsed()/1000+" 秒";}
    }
    static String status(CompletableFuture<?> request){
        return request instanceof Call c&&!c.isDone()?c.status():"";
    }
    static CompletableFuture<String> request(HttpClient http,HttpRequest req,String model,int bytes,boolean ollama,int deadline,String kind){
        var call=new Call();
        var worker=Thread.ofVirtual().name("CraftPilot-model").unstarted(()->{
            boolean streamed=false;
            int httpCode=0,chars=0;
            try{
                var response=http.send(req,HttpResponse.BodyHandlers.ofInputStream());
                call.headers=call.elapsed();httpCode=response.statusCode();
                try(var reader=new BufferedReader(new InputStreamReader(response.body(),StandardCharsets.UTF_8))){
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
                        var responseJson=JsonParser.parseString(body.toString()).getAsJsonObject();
                        var choice=ollama?responseJson:responseJson.getAsJsonArray("choices").get(0).getAsJsonObject();
                        if(!ollama)checkFinish(choice);
                        content=choice.getAsJsonObject("message").get("content").getAsString();
                    }
                    content=content.strip();chars=content.length();
                    if(chars==0||chars>100000)throw new IllegalStateException("format");
                    call.complete(content.replaceFirst("^```(?:json)?\\s*","").replaceFirst("\\s*```$",""));
                }
            }catch(Exception failure){call.completeExceptionally(failure);}
            finally{
                long ms=call.elapsed();
                String state=call.isCancelled()?"取消":call.isCompletedExceptionally()?"失败":"完成";
                last=state+" "+ms+"ms  ·  响应 "+(call.headers<0?"—":call.headers+"ms")+"  ·  首字 "+(call.first<0?"—":call.first+"ms");
                var metrics=new LinkedHashMap<String,Object>();
                metrics.put("time",Instant.now().toString());metrics.put("model",model);metrics.put("status",state);
                metrics.put("http",httpCode);metrics.put("stream",streamed);metrics.put("requestBytes",bytes);
                metrics.put("headersMs",call.headers);metrics.put("firstTextMs",call.first);metrics.put("totalMs",ms);
                metrics.put("outputChars",chars);metrics.put("kind",kind);
                metrics.put("version",Control.VERSION);
                Journal.append(Journal.HOME.resolve("records").resolve("latency.jsonl"),JSON.toJson(metrics));
            }
        });
        call.orTimeout(deadline,TimeUnit.SECONDS).whenComplete((value,error)->{
            if(error!=null&&Thread.currentThread()!=worker)worker.interrupt();
        });
        worker.start();return call;
    }
    private static String finish(JsonObject choice){
        var reason=choice.get("finish_reason");
        return reason==null||reason.isJsonNull()?"":reason.getAsString();
    }
    private static void checkFinish(JsonObject choice){
        String reason=finish(choice);
        if(!reason.isEmpty()&&!reason.equals("stop"))throw new IllegalStateException("incomplete");
    }
    private static String events(BufferedReader reader,Call call)throws IOException{
        var reply=new StringBuilder();
        String line;int bytes=0;
        while((line=reader.readLine())!=null){
            if((bytes+=line.length())>4_000_000)throw new IllegalStateException("size");
            if(!line.startsWith("data:"))continue;
            String chunk=line.substring(5).strip();
            if(chunk.equals("[DONE]"))return reply.toString();
            if(chunk.isEmpty())continue;
            JsonObject part=JsonParser.parseString(chunk).getAsJsonObject();
            if(part.has("error"))throw new IllegalStateException("format");
            var choices=part.getAsJsonArray("choices");
            if(choices==null||choices.isEmpty())continue;
            var choice=choices.get(0).getAsJsonObject();
            var delta=choice.getAsJsonObject("delta");
            if(delta!=null&&delta.has("content")&&delta.get("content").isJsonPrimitive()){
                String text=delta.get("content").getAsString();
                if(!text.isBlank()&&call.first<0)call.first=call.elapsed();
                reply.append(text);
                if(reply.length()>100000)throw new IllegalStateException("size");
            }
            checkFinish(choice);
            if(finish(choice).equals("stop"))return reply.toString();
        }
        throw new IllegalStateException("incomplete");
    }
}
