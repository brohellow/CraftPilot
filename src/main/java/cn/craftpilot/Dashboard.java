package cn.craftpilot;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import java.util.*;
import java.util.concurrent.CompletableFuture;

final class Dashboard extends PilotScreen {
    final int mode;
    private int page,x,y;
    private String note="";
    private java.util.concurrent.Future<?> worker;
    private List<java.nio.file.Path> candidates;
    private boolean confirmed;
    private void background(int operation){
        if(worker!=null&&!worker.isDone())return;
        var brain=Pilot.brain;var client=minecraft;
        note=operation==3?"正在本机听写一句话，最多 14 秒":"处理本机凭据…";
        var work=new java.util.concurrent.FutureTask<Void>(()->{
            try{
                String result=switch(operation){
                    case 0->{WindowsTools.keep(brain);yield "已为所选服务和模型保管";}
                    case 1->WindowsTools.read(brain);
                    case 2->{WindowsTools.forget(brain);yield "已删除所选模型的本机凭据";}
                    default->WindowsTools.voice();
                };
                client.execute(()->{
                    if(client.gui.screen()!=this||Pilot.brain!=brain)return;
                    if(operation==3){if(!result.isBlank())client.gui.setScreen(Panel.example(result));else note="未识别语音";return;}
                    if(operation==1){Brain.useKey(brain.endpoint(),result);note="已载入本次会话，未发请求";}
                    else note=result;
                });
            }catch(Exception e){client.execute(()->note=operation==3?"未识别，请检查 Windows 语音组件和麦克风权限":"操作未完成，请检查模型配置或本机凭据");}
            return null;
        });
        worker=work;Thread.ofVirtual().start(work);
    }
    public void removed(){if(worker!=null&&!worker.isDone())worker.cancel(true);super.removed();}
    private List<String> lines=List.of();
    private List<Directive> queue;
    private CompletableFuture<List<String>> report;
    private static final String[] TITLES={"控制中心","地点与轨迹","操控与安全","模型档案","验收场景","请求耗时","同场景对比","保留物资","执行前预览","技能记忆","发送内容","更多工具","个人口令","任务队列","仓库索引","记录管理","操作反馈","蓝图导入","本机可选功能","记录归档","费用与用量","组件检查","受阻与撤退","技能历史","锁定物品","候选技能","订单备料","模型诊断","矿井设置"};
    Dashboard(int mode){super(Component.literal(TITLES[mode]));this.mode=mode;}
    void open(int n){minecraft.gui.setScreen(new Dashboard(n));}
    void row(int i,String label,Runnable act){btn(0,25+i*23,288,label,act);}
    void btn(int dx,int dy,int w,String text,Runnable act){
        var b=addRenderableWidget(Button.builder(Component.literal(font.plainSubstrByWidth(text,w-8)),v->{
            try{act.run();}catch(Exception ex){note=ex instanceof IllegalStateException?Objects.toString(ex.getMessage(),"无法执行"):"请检查输入";}
        }).bounds(x+dx,y+dy,w,20).build());
        b.setTooltip(Tooltip.create(Component.literal(text)));
    }
    void refresh(){clearWidgets();init();}
    void pages(int size,int per){
        int total=Math.max(1,(size+per-1)/per);if(page>=total)page=total-1;
        if(total>1)btn(194,184,94,(page+1)+"/"+total+" 下一页",()->{page=(page+1)%total;refresh();});
    }
    String flag(boolean b){return b?"开":"关";}
    void toggle(int i,String label,boolean on,Runnable r){row(i,label+"   ·   "+flag(on),()->{r.run();Control.save();refresh();});}
    EditBox input(String hint){
        var f=addRenderableWidget(new EditBox(font,x,y+23,184,20,Component.literal(hint)));
        f.setHint(Component.literal(hint));f.setMaxLength(70);return f;
    }
    protected void init(){
        x=width/2-144;y=height/2-104;
        var cfg=Control.cfg;
        btn(0,184,90,mode==8?"取消任务":"返回",this::onClose);
        switch(mode){
        case 0->{
            int[] entries={1,2,3,4,5,6,7,9,10,11};
            for(int i=0;i<entries.length;i++){int n=entries[i];btn(i%2*146,25+i/2*23,142,TITLES[n],()->open(n));}
            btn(0,140,142,"受阻与撤退",()->open(22));
            btn(146,140,142,"订单备料",()->open(26));
            note="本机记录 · "+(Navigator.enhanced()?"已加载 Cheesecake":"无 Cheesecake，跟随功能不可用");
        }
        case 1->{
            var atlas=Atlas.load(minecraft);
            btn(94,184,96,"个人地图",()->minecraft.gui.setScreen(new Cartography()));
            var f=input("家、仓库、矿口或禁区名称");
            btn(188,23,100,"标记脚下",()->{Atlas.mark(minecraft,f.getValue().strip(),minecraft.player.blockPosition(),false);refresh();});
            var keys=new ArrayList<>(atlas.places.keySet());pages(keys.size(),4);
            for(int i=0;i<4&&page*4+i<keys.size();i++){
                String k=keys.get(page*4+i);var p=atlas.places.get(k).pos();int top=49+i*23;
                btn(0,top,226,k+" · "+p.toShortString()+" · "+(int)Math.sqrt(p.distSqr(minecraft.player.blockPosition()))+"格",()->{
                    if(k.startsWith("禁区"))throw new IllegalStateException("不可直接前往禁区");
                    Atlas.at(minecraft,k);
                    var job=new Mission(minecraft,"返回 "+k);
                    job.direct(new Atlas.Travel(p,atlas.places.get(k).block().isEmpty()?0:2));
                    minecraft.gui.setScreen(null);Pilot.job=job;
                });
                btn(230,top,58,"移除",()->{Atlas.forget(minecraft,k);refresh();});
            }
            btn(0,142,140,"记这里为家",()->{Atlas.mark(minecraft,"家",minecraft.player.blockPosition(),false);refresh();});
            btn(144,142,144,"回家",()->{Atlas.at(minecraft,"家");minecraft.gui.setScreen(null);Pilot.start(minecraft,"回家",false);});
            note=atlas.trail.isEmpty()?"以“禁区”开头的标记限制周围 4 格通行":"最近安全点 "+atlas.trail.getLast().pos().toShortString();
        }
        case 2->{
            toggle(0,"等模型时暂停单人世界",cfg.pause,()->cfg.pause=!cfg.pause);
            toggle(1,"执行前预览与删步",cfg.preview,()->cfg.preview=!cfg.preview);
            toggle(2,"手动移动时立即交还控制",cfg.manual,()->cfg.manual=!cfg.manual);
            toggle(3,"下矿时优先将火把放在右侧",cfg.side,()->cfg.side=!cfg.side);
            row(4,"本轮通关请求上限  "+cfg.calls,()->{cfg.calls=switch(cfg.calls){case 16->32;case 32->64;case 64->128;default->16;};Control.save();refresh();});
            row(5,"采矿方式 · "+List.of("自动","仅采矿物","阶梯","水平分支").get(cfg.mineMode),()->{cfg.mineMode=(cfg.mineMode+1)%4;Control.save();refresh();});
            btn(96,184,192,"矿井范围 "+cfg.mineRadius+" · 步长 "+cfg.mineLength,()->open(28));
            note="验收最多 32 次 · 未配置单价时仅统计用量";
        }
        case 3->{
            pages(cfg.profiles.size(),5);
            for(int i=0;i<5&&page*5+i<cfg.profiles.size();i++){
                var b=cfg.profiles.get(page*5+i);
                btn(0,25+23*i,234,java.net.URI.create(b.endpoint()).getHost()+"  /  "+b.model(),()->minecraft.gui.setScreen(new ModelScreen(b)));
                btn(238,25+23*i,50,"删除",()->{cfg.profiles.remove(b);Control.save();refresh();});
            }
            row(5,"打开模型设置",()->minecraft.gui.setScreen(new ModelScreen()));
            note="保存模型时记录档案，密钥不会写入档案";
        }
        case 4->{
            row(0,"A01  林地掉落与碰撞箱拾取",()->minecraft.gui.setScreen(new RunScreen(Reports.FOREST)));
            row(1,"G01  从木炭到暗矿道插火把",()->minecraft.gui.setScreen(new RunScreen(Reports.LIGHT)));
            row(2,"O01  开局至铁器",()->minecraft.gui.setScreen(new RunScreen("O01 仅核查本轮开局至制作铁镐、铁甲进度，已有装备不算新增。")));
            row(3,"O02  下界准备",()->minecraft.gui.setScreen(new RunScreen("O02 核查进入下界前的装备、打火石、食物、方块和退路，不要进门。")));
            row(4,"O07  末地决战",()->minecraft.gui.setScreen(new RunScreen("O07 核查本轮清水晶、击龙和经出口返回的证据。")));
            note="将使用当前世界，建议先进入副本。选择后仍需点验收";
        }
        case 5,6->{
            if(report==null)report=Reports.read(mode==5);
            pages(lines.size(),9);
            note=mode==5?"仅完成请求参与均值 · 非流式没有首字计时":"按初始环境指纹分组 · 同场景仍需同一存档副本";
        }
        case 7->{
            var f=input("例  torch 12  或 原木 5");
            btn(188,23,100,"设置保留量",()->{
                var a=f.getValue().strip().split(" +");String id=Intent.item(a[0]);int n=Integer.parseInt(a[1]);
                if(n<0||n>4096||!id.matches("[a-z0-9_]{1,48}"))throw new IllegalStateException("物品 ID 或数量不正确");
                if(n==0)cfg.keep.remove(id);else cfg.keep.put(id,n);Control.save();refresh();
            });
            var keys=new ArrayList<>(cfg.keep.keySet());pages(keys.size(),5);
            for(int i=0;i<5&&page*5+i<keys.size();i++){var k=keys.get(page*5+i);row(i+1,k+" × "+cfg.keep.get(k)+"  ·  移除",()->{cfg.keep.remove(k);Control.save();refresh();});}
            btn(95,184,94,"物品锁定",()->open(24));
            note="按材料和存入物品保留，0 为取消";
        }
        case 8->{
            if(queue==null)queue=new ArrayList<>(Pilot.job.remaining());
            pages(queue.size(),6);
            for(int i=0;i<6&&page*6+i<queue.size();i++){
                int at=page*6+i;var d=queue.get(at);
                int top=25+23*i;
                btn(0,top,176,(at+1)+"  "+d.op()+" "+(d.item().isEmpty()?d.x()+","+d.y()+","+d.z():d.item()+" × "+d.n()),()->note="执行时会重新检查材料和目标");
                if(at>0)btn(179,top,27,"↑",()->{Collections.swap(queue,at,at-1);page=(at-1)/6;refresh();});
                if(at+1<queue.size())btn(208,top,27,"↓",()->{Collections.swap(queue,at,at+1);page=(at+1)/6;refresh();});
                btn(238,top,50,"移除",()->{queue.remove(at);refresh();});
            }
            btn(95,184,94,"执行剩余",()->{Pilot.job.approve(queue);minecraft.gui.setScreen(null);Control.thaw=2;});
            note=queue.stream().anyMatch(d->d.op().equals("act")&&d.item().equals("sleep"))?
                "确认使用主世界的床，可能重设出生点":"用箭头调整顺序 · 执行时重新核对材料和目标";
        }
        case 9->{
            var all=Journal.library();pages(all.size(),5);
            row(5,"审核候选技能 · "+Journal.candidates().size(),()->open(25));
            for(int i=0;i<5&&page*5+i<all.size();i++){var a=all.get(page*5+i);row(i,a.goal()+"  ×"+a.runs()+" · 停用",()->{Journal.disable(a);refresh();});}
            btn(95,184,94,"历史版本",()->open(23));note="仅影响本地复用与方案示例";
        }
        case 10->{
            var goal=Panel.previous.strip();
            goal=cfg.aliases.getOrDefault(goal,goal);
            var list=new ArrayList<String>();
            try{
                var context=new Mission(minecraft,goal).context(minecraft,"");
                int bytes=Mission.JSON.toJson(context).getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
                int prompt=Directive.prompt(goal,Navigator.enhanced()).getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
                list.add("普通规划 · 内容 "+bytes+" B · 提示词 "+prompt+" B");
                for(var e:context.entrySet()){
                    String line=e.getKey()+"  "+Mission.JSON.toJson(e.getValue());
                    while(!line.isEmpty()){
                        String piece=font.plainSubstrByWidth(line,286);
                        if(piece.isEmpty())break;
                        list.add(piece);line=line.substring(piece.length());
                    }
                }
            }catch(Exception ex){list.add("请先在 K 面板输入有效的普通任务");}
            lines=list;pages(lines.size(),9);
            btn(95,184,94,"历史 "+flag(cfg.shareMemory),()->{cfg.shareMemory=!cfg.shareMemory;Control.save();page=0;refresh();});
            note="历史默认关闭 · 不含封装和后续现场变化";
        }
        case 11->{
            for(int i=0;i<9;i++){int n=12+i;btn(i%2*146,25+i/2*23,142,TITLES[n],()->open(n));}
            btn(0,140,142,"所选物品",()->minecraft.gui.setScreen(new ItemDetails()));
            btn(146,140,142,"模型诊断",()->open(27));
            btn(146,117,142,"设施预览",()->minecraft.gui.setScreen(new Machines()));note="按住左 Alt 查看容器、报价和工位详情";
        }
        case 12->{
            var f=input("简称=完整命令");btn(188,23,100,"保存口令",()->{
                var a=f.getValue().strip().split("=",2);
                if(a.length!=2||a[0].isBlank()||a[1].isBlank())throw new IllegalStateException("请用等号分隔口令和内容");
                cfg.oldAlias=a[0];cfg.oldText=cfg.aliases.getOrDefault(a[0],"");cfg.aliases.put(a[0],a[1]);
                Control.save();refresh();note=cfg.oldText+" → "+a[1];
            });
            var all=new ArrayList<>(cfg.aliases.keySet());pages(all.size(),4);
            for(int i=0;i<4&&page*4+i<all.size();i++){var a=all.get(page*4+i);row(i+1,a+" → "+cfg.aliases.get(a),()->f.setValue(a+"="+cfg.aliases.get(a)));}
            row(5,"撤回最近一次修改",()->{if(!cfg.oldAlias.isBlank()){if(cfg.oldText.isBlank())cfg.aliases.remove(cfg.oldAlias);else cfg.aliases.put(cfg.oldAlias,cfg.oldText);cfg.oldAlias="";Control.save();refresh();}});
        }
        case 13->{
            var remaining=Mission.previous(minecraft);
            lines=remaining.stream().map(d->d.op()+"  "+d.item()+"  "+d.n()+"  "+d.x()+","+d.y()+","+d.z()).toList();
            pages(lines.size(),9);btn(95,184,94,"续做前编辑",()->{Control.previewNext=true;minecraft.gui.setScreen(null);Pilot.resume(minecraft);});
            note=remaining.isEmpty()?"本次会话没有已暂停的任务": "原队列已暂停 · 面板可续做或提交新任务替换";
        }
        case 14->{
            var atlas=Atlas.load(minecraft);var stock=new ArrayList<String>();
            atlas.stock.forEach((k,v)->{if(atlas.places.containsKey(k)){stock.add(k+" · 上次开箱快照");v.forEach((id,n)->stock.add(id+" × "+n));}});
            if(stock.isEmpty())stock.add("请对准箱子执行「查看库存」");lines=stock;pages(lines.size(),9);note="实际存取前会重新开箱核对数量";
        }
        case 15->{
            if(report==null)report=Reports.history();
            pages(lines.size(),9);row(5,"受阻与撤退 · 查看原因和备用落脚点",()->open(22));
            note="本机记录 · 仅列最近一次异常前后的事件";
        }
        case 16->{
            toggle(0,"任务悬浮条",cfg.labels,()->cfg.labels=!cfg.labels);
            toggle(1,"显示本地寻路小地图",cfg.route,()->cfg.route=!cfg.route);
            toggle(2,"使用原版旁白播报进度",cfg.speech,()->cfg.speech=!cfg.speech);
            toggle(4,"允许主世界用床，可能重设出生点",cfg.allowBed,()->cfg.allowBed=!cfg.allowBed);
            row(3,"打开技能示例",()->minecraft.gui.setScreen(new SkillBook()));
            note="旁白遵循游戏设置 · 间隔至少 4.5 秒";
        }
        case 18->{
            row(0,"Windows · 听写一句，回填后手动确认",()->background(3));
            row(1,"保管当前模型的会话密钥",()->background(0));
            row(2,"为当前模型读取本机密钥",()->background(1));
            row(3,"删除当前模型的本机凭据",()->background(2));
            row(4,"清空当前会话密钥",()->{Brain.useKey("","");note="会话密钥已清空";});
            row(5,"面板按住 F8 听写 · "+(PushToTalk.enabled?"已开":"已关"),()->{PushToTalk.enabled=!PushToTalk.enabled;minecraft.gui.setScreen(new Dashboard(18));});
            note="仅本次游戏有效。松开结束，最多 8 秒";
        }
        case 19->{
            if(candidates==null)candidates=Archive.candidates();
            pages(candidates.size(),5);
            for(int i=0;i<5&&page*5+i<candidates.size();i++){
                var p=candidates.get(page*5+i);
                row(i,p.getFileName().toString().substring(0,20)+" · 标记保留",()->{Archive.pin(p);candidates=null;refresh();});
            }
            row(5,confirmed?"确认移至归档目录":"预览归档 · "+candidates.size()+" 个文件",()->{
                if(!confirmed){confirmed=true;refresh();return;}
                int n=Archive.move(candidates);candidates=null;confirmed=false;refresh();note="已移动 "+n+" 份日志，保留原内容";
            });
            note="仅列 30 天前未标记的任务记录 · 不删除文件";
        }
        case 28->{
            row(0,"支路长度 "+cfg.mineLength+" 格",()->{cfg.mineLength=switch(cfg.mineLength){case 4->8;case 8->12;case 12->16;default->4;};Control.save();refresh();});
            row(1,"距矿口最大距离 "+cfg.mineRadius+" 格",()->{cfg.mineRadius=switch(cfg.mineRadius){case 32->64;case 64->96;case 96->128;default->32;};Control.save();refresh();});
            row(2,"采矿方式 · "+List.of("自动","天然洞穴","阶梯","水平分支").get(cfg.mineMode),()->{cfg.mineMode=(cfg.mineMode+1)%4;Control.save();refresh();});
            row(3,"矿口补给箱自动续采 · "+(cfg.mineSupply?"已授权":"关闭"),()->{cfg.mineSupply=!cfg.mineSupply;Control.save();refresh();});
            row(4,"返回操控与安全",()->open(2));note="登记矿口旁的「补给箱」，允许取火把、面包及普通镐";
        }
        case 27->{
            if(report==null)report=Reports.recentCalls();
            if(lines.isEmpty())note="正在读取最近的请求记录";
            else {pages(lines.size(),9);note="只记录性能、结束原因和长度，不保存回复正文";}
            btn(95,184,94,"刷新",()->open(27));
        }
        case 25->{
            var all=Journal.candidates();pages(all.size(),5);
            for(int i=0;i<5&&page*5+i<all.size();i++){
                var v=all.get(page*5+i);int top=25+i*24;
                btn(0,top,179,"×"+v.runs()+" "+v.goal()+" · "+v.steps(),()->note="悬停查看动作列表");
                btn(181,top,51,"保存",()->{Journal.review(v,true);refresh();});
                btn(235,top,53,"丢弃",()->{Journal.review(v,false);refresh();});
            }
            note="同方案完成两次后可保存，不自动执行"; 
        }
        case 26->{
            var plan=Directive.local(Panel.previous.strip());
            var list=new ArrayList<String>();
            if(plan.stream().noneMatch(d->d.op().equals("craft")))list.add("先在面板输入订单或合成指令");
            else{
                for(var step:plan)if(step.op().equals("craft"))list.add(step.item()+"  现有 "+Workshop.count(minecraft,step.item())+" / 目标 "+step.n());
                var missing=Workshop.order(minecraft,plan);var a=Atlas.load(minecraft);var box=a.places.get("出货箱");
                Map<String,Integer> stock=Map.of();
                if(box!=null&&minecraft.level.isLoaded(box.pos())&&Pilot.block(minecraft,box.pos()).equals(box.block()))
                    for(var e:a.stock.entrySet())if(a.places.containsKey(e.getKey())&&a.places.get(e.getKey()).pos().equals(box.pos()))stock=e.getValue();
                if(missing.isEmpty())list.add("按当前配方与库存，材料已备齐");
                else if(!OrderSupply.allocation(missing,stock).isEmpty()&&plan.stream().allMatch(d->d.op().equals("craft"))){
                    btn(95,184,94,"按缺口取料",()->{
                        var step=new OrderSupply(minecraft,plan);
                        var job=new Mission(minecraft,"按缺口取料");job.direct(step);
                        minecraft.gui.setScreen(null);Pilot.job=job;
                    });
                }
                for(var e:missing.entrySet()){
                    String id=e.getKey();int n=e.getValue();int available=0;
                    for(var entry:stock.entrySet())if(entry.getKey().equals(id)||ProtectedStacks.group(entry.getKey()).equals(id))available+=entry.getValue();
                    list.add(id+" 缺 "+n+" · 出货箱快照 "+available+" · 预计另需 "+Math.max(0,n-available));
                }
            }
            lines=list;pages(lines.size(),9);note="先登记出货箱并查看库存，实际转移须重新核对";
        }
        case 24->{
            row(0,"锁定主手同种同属性物品",()->{
                var stack=minecraft.player.getMainHandItem();
                if(stack.isEmpty())throw new IllegalStateException("请先手持要保护的物品");
                cfg.protectedItems.add(ProtectedStacks.key(stack));Control.save();refresh();
            });
            var keys=new ArrayList<>(cfg.protectedItems);pages(keys.size(),5);
            for(int i=0;i<5&&page*5+i<keys.size();i++){
                String id=keys.get(page*5+i);row(i+1,"解锁 · "+id,()->{cfg.protectedItems.remove(id);Control.save();refresh();});
            }
            int slot=minecraft.player.getInventory().getSelectedSlot();
            btn(95,184,94,(cfg.protectedSlots.contains(slot)?"解锁":"锁定")+"第"+(slot+1)+"格",()->{
                if(!cfg.protectedSlots.remove(slot))cfg.protectedSlots.add(slot);Control.save();refresh();
            });
            note="已锁快捷栏 "+cfg.protectedSlots.stream().map(i->i+1).toList()+" · 属性改变需重设";
        }
        case 23->{
            var history=Journal.versions();pages(history.size(),6);
            for(int i=0;i<6&&page*6+i<history.size();i++){
                var v=history.get(page*6+i);
                row(i,"恢复 · "+v.time()+"  "+v.goal()+" · "+v.steps().size()+" 步",()->{Journal.restore(v);open(9);});
            }
            note=history.isEmpty()?"暂无停用或替换过的技能":"恢复仅更新本地库，不立即执行";
        }
        case 22->{
            row(0,"受阻 · "+Recovery.last(minecraft),()->note="悬停可查看完整原因");
            var route=Recovery.exits(minecraft);
            for(int i=0;i<2;i++){
                if(i>=route.size()){
                    row(i+1,(i==0?"最近落脚点":"备用落脚点")+" · 附近没有已复核的记录",()->note="需有已加载、无近敌且可以站立的历史路标");
                }else{
                    var q=route.get(i);
                    row(i+1,(i==0?"退回最近落脚点 ":"退回备用落脚点 ")+q.toShortString(),()->Recovery.retreat(minecraft,q));
                }
            }
            row(3,"查看原队列或编辑后重试",()->open(13));
            row(4,"修改任务或补给后重发",()->minecraft.gui.setScreen(new Panel()));
            row(5,"沿原路退回 · 最多 12 个已复核路标",()->Recovery.retrace(minecraft));
            note="仅核对落脚点，途中仍会检查障碍和威胁";
        }
        case 21->{btn(95,184,94,"读取地图扩展",()->note="已导入 "+Integration.externalMap(minecraft)+" 个路标");lines=Integration.versions();pages(lines.size(),9);note="支持 Java 25 · Minecraft 26.2 · 可选 Cheesecake 0.6.0";}
        case 20->{
            var f=input("每次最高费用  总预算");
            btn(188,23,100,"设为本轮上限",()->{
                var parts=f.getValue().strip().split(" +");
                double unit=Double.parseDouble(parts[0]),budget=Double.parseDouble(parts[1]);
                if(!Double.isFinite(unit)||!Double.isFinite(budget)||unit<0||budget<0||unit==0&&budget>0)throw new IllegalStateException("请输入有效金额");
                cfg.price=unit;cfg.money=budget;Control.save();refresh();
            });
            row(2,"清除费用限制",()->{cfg.price=0;cfg.money=0;Control.save();refresh();});
            row(3,"按模型查看耗时和请求量",()->open(5));
            row(5,"单次模型等待上限 "+cfg.deadline+" 秒",()->{cfg.deadline=switch(cfg.deadline){case 45->90;case 90->120;case 120->180;default->45;};Control.save();refresh();});
            row(4,"不完整响应 · 最多重试 "+cfg.retries+" 次",()->{cfg.retries=(cfg.retries+1)%3;Control.save();refresh();});
            note=cfg.price==0?"未设单价，只统计请求 · 金额使用相同币种":"估算上限 "+cfg.price+" / 次，预算 "+cfg.money+" · 最多 "+cfg.limit()+" 次";
        }
        case 17->{
            row(0,"从剪贴板读取方舟 JSON 并预览",()->{
                String raw=minecraft.keyboardHandler.getClipboard().strip();
                if(raw.length()>32768)throw new IllegalStateException("蓝图过大");
                var d=Design.parse(raw);Site.preview(minecraft,"导入蓝图",raw,d);minecraft.gui.setScreen(new PlanView(Site.latest));
            });
            row(1,"将当前蓝图复制为 JSON",()->{
                var site=Site.load(minecraft);if(site==null)throw new IllegalStateException("没有蓝图");
                minecraft.keyboardHandler.setClipboard(site.data.raw());note="仅复制原始蓝图，不含当前位置";
            });
            row(2,"导入剪贴板中的 v1 地图路标",()->note="已导入 "+Integration.importMap(minecraft)+" 个路标");
            row(3,"查看游戏及模组版本",()->open(21));
            row(4,"导入结构 JSON 或 Sponge 蓝图",()->minecraft.gui.setScreen(new BlueprintImport()));
            note="建筑仅接受方舟 parts 格式 · 建造前仍需确认";
        }
        }
    }
    public void tick(){if(report!=null&&report.isDone()&&lines.isEmpty()){lines=report.getNow(List.of("正在读取"));refresh();}}
    public void onClose(){
        if(mode==8){Pilot.stop(minecraft,"已取消计划");minecraft.gui.setScreen(new Panel());}
        else if(mode==0)minecraft.gui.setScreen(new Panel());
        else if(mode==23||mode==25)open(9);
        else if(mode==24)open(7);
        else if(mode==21)open(17);
        else if(mode>=12&&mode<=20||mode==27)open(11);
        else open(0);
    }
    public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float t){
        super.extractRenderState(g,mx,my,t);
        g.text(font,"方舟   /   "+TITLES[mode],x,y+3,0xff82efca);
        g.text(font,"J 急停",x+249,y+3,0xfff2ce83);
        for(int i=0;i<9&&9*page+i<lines.size();i++)g.text(font,font.plainSubstrByWidth(lines.get(page*9+i),288),x,y+24+i*15,i%3==0?0xff82efca:0xffe7edea);
        g.centeredText(font,font.plainSubstrByWidth(note,288),width/2,y+168,0xfff6cf96);
    }
}
