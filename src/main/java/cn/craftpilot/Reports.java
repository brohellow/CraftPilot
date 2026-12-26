package cn.craftpilot;
import com.google.gson.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.item.ItemEntity;

final class Reports {
    static final Path dir=Journal.HOME.resolve("records");
    static final String FOREST="A01 林地拾取。只捡原木，分别核对平地、树根、斜坡、树叶上的拾取事件、入包量、耗时和节点。直走应为0节点。缺场景应选证据不足。";
    static final String LIGHT="G01 无煤开局，采木制炉，用木板烧原木，合成火把，在暗矿道插一支。核对本轮木炭产出、火把、方块和亮度变化，缺证据选证据不足。";
    static String scene(Minecraft m,Map<String,Object> initial,String test){
        var q=m.player.blockPosition();var s=new StringBuilder(test).append(m.level.dimension()).append(initial.get("inventory"))
            .append(initial.get("health")).append(initial.get("hunger")).append(initial.get("light")).append(m.player.getYRot());
        for(var v:BlockPos.betweenClosed(q.offset(-4,-2,-4),q.offset(4,4,4)))s.append('|').append(Pilot.block(m,v));
        m.level.getEntitiesOfClass(ItemEntity.class,m.player.getBoundingBox().inflate(10)).stream().map(e->
            SurvivalHands.item(e.getItem())+"*"+e.getItem().getCount()+"@"+e.blockPosition().subtract(q).toShortString()).sorted().forEach(s::append);
        return UUID.nameUUIDFromBytes(s.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
    }
    static String str(JsonObject r,String key){return r.has(key)?r.get(key).getAsString():"未知";}
    static long num(JsonObject r,String key){return r.has(key)?r.get(key).getAsLong():-1;}
    static class Group{
        long ticks,worst,slow;int n,ok,fail,miss,unknown,retries,length,broken,empty;long sent,cap,generated;long total,headers,first,bytes,firstN,nodes,stuck,calls,tries,got;
        void add(JsonObject r,boolean latency){
            n++;
            if(latency){
                if(num(r,"attempt")>0)retries++;
                switch(str(r,"error")){case "length"->length++;case "short","io","stream_error"->broken++;case "empty"->empty++;}
                sent+=Math.max(0,num(r,"requestBytes"));generated+=Math.max(0,num(r,"outputTokens"));
                if(!"完成".equals(str(r,"status"))){fail++;return;}
                ok++;headers+=num(r,"headersMs");total+=num(r,"totalMs");bytes+=num(r,"requestBytes");
                if(num(r,"firstTextMs")>=0){first+=num(r,"firstTextMs");firstN++;}
            }else{
                switch(str(r,"verdict")){case "pass"->ok++;case "fail"->fail++;case "inconclusive"->miss++;default->unknown++;}
                total+=num(r,"elapsedMs");calls+=num(r,"calls");nodes+=num(r,"nodes");stuck+=num(r,"stuck");
                tries+=num(r,"tries");got+=num(r,"got");
                if(r.has("assistantTicks")){
                    var detail=r.getAsJsonObject("assistantTicks");
                    ticks+=Math.max(0,num(detail,"ticks"));slow+=Math.max(0,num(detail,"above2ms"));
                    worst=Math.max(worst,num(detail,"worstMicros"));
                }
            }
        }
    }
    static CompletableFuture<List<String>> history(){
        return CompletableFuture.supplyAsync(()->{
            try(var files=Files.list(dir)){
                for(var f:files.filter(p->p.getFileName().toString().matches("[0-9]+-.*[.]jsonl")).sorted(Comparator.reverseOrder()).limit(40).toList()){
                    try(var rows=Files.lines(f)){
                        var ring=new ArrayDeque<String>();int after=-1;
                        for(var line:(Iterable<String>)rows::iterator){
                            var r=JsonParser.parseString(line).getAsJsonObject();String type=str(r,"type");
                            if(!Set.of("pickup","action","start","failure","stop","result","interrupted","stuck","torch","decision","verdict").contains(type))continue;
                            if(after<0&&ring.size()>=4)ring.removeFirst();
                            var detail=r.get("detail");String summary=detail!=null&&detail.isJsonPrimitive()?detail.getAsString():"";
                            if(type.equals("start"))summary="";
                            ring.add(type+" · "+summary);
                            if(after<0&&Set.of("failure","interrupted","stuck").contains(type))after=4;
                            else if(after>=0&&--after==0)break;
                        }
                        if(after>=0)return List.copyOf(ring);
                    }catch(Exception ignored){}
                }
            }catch(Exception ignored){}
            return List.of("近期未找到异常事件");
        });
    }
    static CompletableFuture<List<String>> recentCalls(){
        return CompletableFuture.supplyAsync(()->{
            var path=dir.resolve("latency.jsonl");var lines=new ArrayList<String>();
            try(var file=new java.io.RandomAccessFile(path.toFile(),"r")){
                long size=file.length();file.seek(Math.max(0,size-65536));
                byte[] buffer=new byte[(int)Math.min(size,65536)];file.readFully(buffer);
                var rec=new String(buffer,java.nio.charset.StandardCharsets.UTF_8).split("\n");
                for(int i=rec.length-1;i>=0&&lines.size()<90;i--)try{
                    var r=JsonParser.parseString(rec[i]).getAsJsonObject();
                    String error=switch(str(r,"error")){
                        case "length"->"输出达到上限";case "short"->"流提前结束";case "empty"->"无正文";case "invalid_json"->"格式不完整";
                        case "io"->"网络中断";case "timeout"->"超时";case "filter"->"上游拦截";case "unsupported"->"结束状态不支持";
                        case "cancel"->"用户取消";case "","未知"->str(r,"status");default->str(r,"error");
                    };
                    String time=java.time.Instant.parse(str(r,"time")).atZone(java.time.ZoneId.systemDefault()).toLocalTime().withNano(0).toString();
                    lines.add(time+" · "+str(r,"kind")+" · "+error+" · "+str(r,"model"));
                    lines.add("  HTTP "+num(r,"http")+" · "+num(r,"totalMs")+" ms · "+(num(r,"attempt")>0?"重试 "+num(r,"attempt"):"首次")+" · "+(r.get("stream").getAsBoolean()?"流式":"完整返回"));
                    lines.add("  上限 "+(num(r,"maxTokens")<=0?"未指定":num(r,"maxTokens"))+" · 推理字符 "+(num(r,"reasonChars")<0?"—":num(r,"reasonChars"))+" · 正文 "+num(r,"outputChars"));
                }catch(Exception ignored){}
            }catch(Exception ignored){}
            return lines.isEmpty()?List.of("暂无请求记录"):List.copyOf(lines);
        });
    }
    static CompletableFuture<List<String>> read(boolean latency){
        return CompletableFuture.supplyAsync(()->{
            var groups=new TreeMap<String,Group>();var out=new ArrayList<String>();
            var path=dir.resolve(latency?"latency.jsonl":"comparisons.jsonl");
            if(!Files.isRegularFile(path))return List.of("尚无记录");
            try(var lines=Files.lines(path)){
                lines.forEach(line->{try{
                    var r=JsonParser.parseString(line).getAsJsonObject();
                    String key=latency?str(r,"kind")+" · "+str(r,"model")+" · "+str(r,"version"):str(r,"case")+" "+str(r,"scene").substring(0,8)+" · "+str(r,"version")+" · "+str(r,"model");
                    groups.computeIfAbsent(key,k->new Group()).add(r,latency);
                }catch(RuntimeException ignored){}});
            }catch(Exception ex){return List.of("记录暂不可读");}
            groups.forEach((key,g)->{
                out.add(key+"  ×"+g.n+((latency?g.ok:g.n)<5?"  样本不足":""));
                if(latency){
                    long den=Math.max(1,g.ok);
                    out.add(g.ok==0?"无完成样本":"平均响应头 "+g.headers/den+" · 首字 "+(g.firstN==0?"无":g.first/g.firstN)+" · 总计 "+g.total/den+" ms");
                    out.add("未完成 "+g.fail+" · 平均发送 "+g.sent/g.n+" B · 首字样本 "+g.firstN);
                    out.add("超限 "+g.length+" · 断流 "+g.broken+" · 空正文 "+g.empty+" · 重试 "+g.retries);
                    out.add("共发送 "+g.sent+" B · 已报告输出 "+g.generated+" token");
                }else{
                    out.add("通过 "+g.ok+" 未过 "+g.fail+" 证据不足 "+g.miss+" 无判定 "+g.unknown);
                    out.add("均耗"+g.total/g.n+"ms 请求"+g.calls+" 卡住"+g.stuck+" 节点"+g.nodes+" 入包"+g.got+"/"+g.tries);
                    if(g.ticks>0)out.add("助手峰值 "+g.worst+" μs · 超2ms "+g.slow+"/"+g.ticks+" 刻");
                }
            });
            if(out.isEmpty())out.add("尚无可用样本");return List.copyOf(out);
        });
    }
}
