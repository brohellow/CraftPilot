"""Start a fresh model-only laboratory. No test outcome is inferred by this launcher."""
from build import *
from deps import smart_loader
import uuid, time, json, getpass, hashlib, re, argparse
base=pathlib.Path(os.environ.get("CRAFTPILOT_INSTANCE",r"D:\H\soft\pcl2\.minecraft\versions\26.2-CraftPilot-Smart"))
assets=base.parent.parent/"assets"
if not (assets/"indexes"/"32.json").is_file():raise SystemExit("未找到 26.2 游戏资源")
from urllib.parse import urlparse
cli=argparse.ArgumentParser()
cli.add_argument("--scene",choices=["1","2","3","4","5","6"])
cli.add_argument("--baseline",action="store_true",help="使用本地归档的 0.7.2 进行同场景对照，仅限本机 Qwen")
cli.add_argument("--qwen",action="store_true",help="仅使用本机 Ollama qwen3:8b")
cli.add_argument("--stored",action="store_true",help="只读取该地址及模型对应的 Windows 本机保管凭据")
cli.add_argument("--training-probe",action="store_true",help="仅本机 Qwen，在变体世界旁路采样，不回写正式实例")
cli.add_argument("--variant",type=int,choices=range(0,9),default=0)
cli.add_argument("--kaixin",action="store_true")
cli.add_argument("--empty-start",action="store_true")
cli.add_argument("--trained",action="store_true")
cli.add_argument("--stone-start",action="store_true")
cli.add_argument("--natural",action="store_true",help="Generate a fresh regular survival world; no fixture blocks, items or teleport")
cli.add_argument("--seed",type=int,help="Reproduce a natural world; default chooses a new random seed")
cli.add_argument("--natural-policy",choices=("baseline","explore-v1","progression-v1"),default="baseline",help="Natural-world baseline, bounded exploration, or ordinary continuous progression candidate")
cli.add_argument("--natural-seconds",type=int,help="Progression-v1 ordinary survival budget; default 900 seconds")
cli.add_argument("--defer-review",action="store_true",help="Natural only: save objective evidence now, leave independent local Qwen review pending")
cli.add_argument("--visible",action="store_true",help="Display the training probe on the active desktop")
args=cli.parse_args()
hidden=args.training_probe and not args.visible
natural=args.natural
defer_review=args.defer_review
if defer_review and not natural:raise SystemExit("--defer-review requires --natural")
if args.seed is not None and not natural:raise SystemExit("--seed requires --natural")
if args.natural_policy!="baseline" and not natural:raise SystemExit("--natural-policy requires --natural")
natural_policy=args.natural_policy
progression=natural and natural_policy=="progression-v1"
if args.natural_seconds is not None and not progression:raise SystemExit("--natural-seconds requires progression-v1")
episode_seconds=args.natural_seconds if args.natural_seconds is not None else 900 if progression else 360
if progression and not 300<=episode_seconds<=1800:raise SystemExit("Progression episode budget must be 300–1800 seconds")
run_timeout=episode_seconds+120 if progression else 360
if natural and not (args.training_probe and args.kaixin and args.trained and args.qwen and args.empty_start and args.stone_start and args.scene=="6" and args.variant==0):
    raise SystemExit("--natural needs the local trained, empty stone-start probe (scene 6; no fixture variant)")
if natural:
    import secrets
    natural_seed=args.seed if args.seed is not None else secrets.randbits(63)
    if not -(1<<63)<=natural_seed<(1<<63):raise SystemExit("Seed must be a signed 64-bit integer")
if args.stone_start and not (args.empty_start and args.trained):raise SystemExit("Stone test needs --trained --empty-start")
stone_start=args.stone_start
if args.trained and not (args.kaixin and (args.empty_start or args.scene=="2")):raise SystemExit("Untrained scenario")
if args.kaixin and not (args.training_probe and args.qwen):raise SystemExit("Kaixin requires isolated probe and Qwen judge")
if args.empty_start and not (args.kaixin and args.scene=="6"):raise SystemExit("Empty start requires Kaixin scene 6")
empty_start=args.empty_start
trained=args.trained
if args.variant and not args.training_probe:raise SystemExit("variant requires --training-probe")
variant=args.variant
if args.training_probe and (not args.qwen or args.baseline or args.scene not in ("1","2","6")):raise SystemExit("需要本机 Qwen 与指定基础场景")
if args.qwen:
 conf=dict(endpoint="http://127.0.0.1:11434/api/chat",model="qwen3:8b",keyEnv="CRAFTPILOT_API_KEY",maxSteps=16,compatible=False)
 host=urlparse(conf["endpoint"])
else:
 conf=json.loads((base/"config"/"craftpilot.json").read_text("utf-8-sig"))
 host=urlparse(conf["endpoint"])
 if host.scheme!="https" and host.hostname not in ("localhost","127.0.0.1","::1"):raise SystemExit("拒绝不安全的模型地址")
print("开心负责动作，Qwen 负责验收" if args.kaixin else "仅使用模型 "+conf["model"],"主机",host.hostname)
choice=args.scene or input("输入 1 林地拾取，2 木炭照明，3 模拟请求中断，4 收集与经验，5 双炉，6 持斧整树，其他退出 > ").strip()
if choice not in ("1","2","3","4","5","6"):raise SystemExit()
mode={"1":"lab-forest","2":"lab-light","3":"lab-fault","4":"lab-xp","5":"lab-furnace","6":"lab-axe"}[choice]
work=cache/("pilot-sandbox-"+("lab-natural" if natural else mode)+"-"+str(time.time_ns()))
work.mkdir();(work/"mods").mkdir();(work/"config").mkdir()
if not args.training_probe:prepare(True);smart_loader()
mod=dest/"CraftPilot-0.7.7+26.2.jar"
lab_src=pathlib.Path("tests/smoke")
if args.kaixin:
 sys.path.insert(0,str(root/"Kaixin"/"scripts"))
 from lab_gateway import start_lab
 server=start_lab(work,choice,empty_start,args.trained,natural=natural,natural_policy=natural_policy,natural_seed=natural_seed if natural else None)
 conf.update(endpoint="http://127.0.0.1:"+str(server.server_port)+"/api/chat",model="Kaixin-lab")
 mod=build('src/main/java',work/'mod-classes',work/'Kaixin-probe.jar','src/main/resources',';'+str(cheesecake()))
if args.baseline:
 if choice in ("4","5","6"):raise SystemExit("历史版本没有该场景")
 if not args.qwen:raise SystemExit("对照仅允许本机 Qwen")
 import zipfile
 mod=dest/"CraftPilot-0.7.2+26.2.jar"
 archive=dest/"CraftPilot-0.7.2-source.zip"
 if hashlib.sha256(mod.read_bytes()).hexdigest()!="f13a402d43451137a3cf5ff2d58d20a82f68a7b278ec1b5146663942a7126cf9" or hashlib.sha256(archive.read_bytes()).hexdigest()!="35c636d0ffda43c9c711d3c5475cec724b896cda676e08eb2e1cedd131e21981":raise SystemExit("历史构建不匹配")
 lab_src=work/"baseline-src";lab_src.mkdir()
 with zipfile.ZipFile(archive) as z:
  for name in z.namelist():
   if name.startswith("tests/smoke/") and name.endswith(".java"):(lab_src/pathlib.PurePosixPath(name).name).write_bytes(z.read(name))
shutil.copy2(mod,work/"mods");shutil.copy2(cheesecake(),work/"mods")
build(lab_src,work/"compile" if args.training_probe else "model-lab-build",work/"mods/check.jar","tests/resources",";"+str(mod))
env=os.environ.copy()
env.pop("CRAFTPILOT_API_KEY",None)
if host.hostname not in ("localhost","127.0.0.1","::1"):
 if args.stored:
  if host.username or host.password or host.query or host.fragment:raise SystemExit("请先核对保存的模型地址")
  ident=uuid.UUID(bytes=hashlib.md5((conf["endpoint"]+"|"+conf["model"]).encode("utf8")).digest(),version=3)
  cred=base/"CraftPilotMemory"/"credentials"/(str(ident)+".dat")
  if not cred.is_file() or cred.stat().st_size>24000:raise SystemExit("此服务和模型尚未保管凭据")
  encoded=cred.read_text("ascii").strip()
  if not re.fullmatch("[a-fA-F0-9]{64,24000}",encoded):raise SystemExit("无效的凭据文件")
  exe=pathlib.Path(os.environ["SystemRoot"])/"System32/WindowsPowerShell/v1.0/powershell.exe"
  ps="$ErrorActionPreference='Stop';$s=ConvertTo-SecureString -String ([Console]::ReadLine());$c=[Net.NetworkCredential]::new('local',$s);[Console]::Write($c.Password)"
  proc=subprocess.run([str(exe),"-NoProfile","-NonInteractive","-WindowStyle","Hidden","-Command",ps],input=encoded.encode("ascii"),capture_output=True,timeout=10)
  if proc.returncode or not re.fullmatch(b"[!-~]{1,4096}",proc.stdout):raise SystemExit("无法读取此模型保管的密钥")
  key=proc.stdout.decode("ascii")
 else:key=getpass.getpass("本次实验专用 Key（不显示，不写入配置）> ").strip()
 if not key:raise SystemExit("已取消")
 conf["keyEnv"]="CRAFTPILOT_API_KEY";env["CRAFTPILOT_API_KEY"]=key
(work/"config"/"craftpilot.json").write_text(json.dumps({k:conf[k] for k in ("model","endpoint","keyEnv","maxSteps","compatible") if k in conf}),encoding="utf8")
(work/"options.txt").write_text("version:0\nlang:zh_cn\nonboardAccessibility:false\npauseOnLostFocus:false\nrenderDistance:6\nsimulationDistance:5\nmaxFps:50\n")
cp=str(cache/"smart-loader/*")+";"+ ";".join(str(p) for p in (cache/"lib").glob("*.jar") if not p.name.startswith(("fabric-loader-","sponge-mixin-","asm-")))
probe=args.training_probe
args=[jdk/"java","-Xmx2400m","--enable-native-access=ALL-UNNAMED","-Dpilot.sandbox=true","-Dpilot.run="+mode,"-cp",cp,"net.fabricmc.loader.impl.launch.knot.KnotClient","--gameDir",str(work),"--version","26.2","--assetsDir",str(assets),"--assetIndex","32","--accessToken","0","--username","PilotTest","--uuid",uuid.uuid4().hex,"--userType","legacy","--width","960","--height","540"]
if hidden:
 args.insert(1,"-Dpilot.backgroundTest=true")
 if natural:args.insert(1,"-Dpilot.noNativeCursor=true")
 with (work/"options.txt").open("a") as options:options.write("soundCategory_master:0.0\n")
if probe:
 if stone_start:args.insert(1,"-Dpilot.stoneStart=true")
 if natural:args.insert(1,"-Dpilot.naturalSeed="+str(natural_seed))
 if progression:
  args.insert(1,"-Dpilot.naturalPolicy=progression-v1")
  if os.environ.get("KAIXIN_CANOPY_TRIAL")=="1":
   args.insert(1,"-Dpilot.canopyTrial=true")
   if os.environ.get("KAIXIN_TRIAL_ARM")=="learned" and os.environ.get("KAIXIN_TERRAIN_FILE"):
    raw_ground=pathlib.Path(os.environ["KAIXIN_TERRAIN_FILE"]).read_bytes()
    ground_sha=hashlib.sha256(raw_ground).hexdigest()
    if ground_sha!=os.environ["KAIXIN_TERRAIN_SHA"]:raise ValueError("Unexpected terrain model file")
    with (work/"terrain-model.json").open("xb") as dest_ground:dest_ground.write(raw_ground)
    args.insert(1,"-Dpilot.terrainScore=true")
    args.insert(1,"-Dpilot.terrainSha="+ground_sha)
    server.progression_metadata["terrain_sha256"]=ground_sha
  if os.environ.get("KAIXIN_TRIAL_ARM") in ("route","field","learned"):
   args.insert(1,"-Dpilot.naturalRoutes=true")
  if os.environ.get("KAIXIN_TRIAL_ARM") in ("field","learned"):
   args.insert(1,"-Dpilot.naturalField=true")
  args.insert(1,"-Dpilot.naturalSeconds="+str(episode_seconds))
 if empty_start:args.insert(1,"-Dpilot.emptyStart=true")
 args.insert(1,"-Dpilot.trainingProbe=true")
 args.insert(1,"-Dpilot.trainingVariant="+str(variant))
 holdout=dict(version=1,variant=variant,scene=choice,model=conf["model"],empty_start=empty_start,stone_start=stone_start,trained=trained,judge="qwen3:8b")
 if natural:holdout.update(world="normal-natural",seed=natural_seed,goal="stone_pickaxe",bonus_chest=False,fixtures=False,natural_policy=natural_policy)
 if progression:
  holdout.update(goal="ordinary_survival",episode_seconds=episode_seconds,progression_version=1,
                 progression_sources=server.progression_metadata,probe_jar_sha256=hashlib.sha256(mod.read_bytes()).hexdigest(),
                 test_jar_sha256=hashlib.sha256((work/"mods"/"check.jar").read_bytes()).hexdigest())
 if defer_review:holdout["review_mode"]="deferred"
 (work/"holdout.json").write_text(json.dumps(holdout),encoding="utf8")
print("独立记录目录",work/"CraftPilotMemory"/"records")
launch_error=None
try:
 with (work/"client.log").open("wb") as out:
  if hidden:
   from private_desktop import run as private_run
   private_run(args,work,env,out,timeout_seconds=run_timeout) if progression else private_run(args,work,env,out)
  else:subprocess.run(args,cwd=work,env=env,stdout=out,stderr=subprocess.STDOUT,timeout=run_timeout if probe else None,check=True)
except Exception as exc:
 if not (natural and defer_review):raise
 launch_error=type(exc).__name__+": "+str(exc)
 print("NATURAL LAUNCH ERROR",launch_error,flush=True)
if natural:
 from natural_report import summarize
 summarize(work,natural_seed,defer_review=defer_review,launch_error=launch_error)
 raise SystemExit(1 if launch_error else 0)
p=work/"CraftPilotMemory"/"records"/"comparisons.jsonl"
if p.exists():
 for row in p.read_text(encoding="utf8").splitlines():
  print("原样记录",row)
  if probe:continue
  target=base/"CraftPilotMemory"/"records"
  target.mkdir(parents=True,exist_ok=True)
  name=json.loads(row).get("file","")
  if re.fullmatch(r"[0-9]+-[0-9a-f-]+[.]jsonl",name) and (p.parent/name).is_file() and not (target/name).exists():
   with (target/name).open("xb") as dest_file:dest_file.write((p.parent/name).read_bytes())
  with (target/"comparisons.jsonl").open("a",encoding="utf8") as out:out.write(row+"\n")
elif probe:raise SystemExit("隔离演练未产生记录，保留日志")
else:print("没有收到模型判定。保留本次日志。")
