"""Opt-in private project backup. Copy only fixed outputs, never the game directory."""
from pathlib import Path
from datetime import datetime,timezone
import sys,os,json,hashlib,subprocess as sp,uuid,re,zipfile,shutil,time
ROOT=Path(__file__).resolve().parent
REPO='brohellow/CraftPilot'
REMOTE='https://github.com/'+REPO+'.git'
SOURCES='build.py bundle.py deps.py demo.py gallery.py human_demos.py install_pcl.py mc_basics.py mc_replay.py mc_review.py mc_teacher.py model_lab.py progression.py run_test.py smoke.py train_mc.py train_player.py verify_demo.py github_sync.py README.md .gitignore 方舟隔离验收.cmd 通关手册.md GitHub同步说明.md GitHub补传.cmd'.split()
OUTPUTS={'player':['summary.json','tool_preference.json','sprint_gru.pt','validation_loss.json'],
         'basics':['policy.json','stats.json','loss.jsonl'],'policy':['policy.json']}
def exe(*cmd,timeout=45):
    p=sp.run(cmd,cwd=ROOT,stdout=sp.PIPE,stderr=sp.PIPE,timeout=timeout,env={**os.environ,'GIT_TERMINAL_PROMPT':'0'})
    if p.returncode:raise RuntimeError(cmd[0]+' '+cmd[1]+' failed: '+p.stderr.decode('utf8','replace')[-300:])
    return p.stdout.decode('utf8','replace').strip()
def git(*a):return exe('git',*a)
def enabled():
    return (ROOT/'.git'/'craftpilot-private-sync').is_file() and os.getenv('CRAFTPILOT_NO_SYNC')!='1'
def safe(p):
    if not p.resolve().is_relative_to(ROOT) or p.is_symlink() or p.stat().st_size>45_000_000:raise ValueError('Blocked path or size: '+p.name)
    raw=p.read_bytes()
    if re.search(rb'(?:sk-[a-zA-Z0-9_-]{20,}|gh[pousr]_[a-zA-Z0-9]{25}|github_pat_[0-9A-Za-z_]{25}|-----BEGIN (?:RSA |OPENSSH )?PRIVATE KEY)',raw):raise ValueError('Check secrets in '+p.name)
    return raw
def snapshot(kind,folder):
    v=json.loads((ROOT/'src/main/resources/fabric.mod.json').read_text('utf8'))['version']
    if not re.fullmatch(r'\d+\.\d+\.\d+',v):raise ValueError('Invalid version')
    now=datetime.now(timezone.utc)
    stamp=now.strftime('%Y%m%dT%H%M%SZ')+'-'+uuid.uuid4().hex[:8]
    tag='v'+v if kind=='build' else 'train-'+kind+'-'+stamp
    if kind=='build':
        paths=[ROOT/'dist'/('CraftPilot-'+v+'+26.2.jar')]
        with zipfile.ZipFile(paths[0]) as z:
            if json.loads(z.read('fabric.mod.json'))['version']!=v or z.testzip():raise ValueError('JAR version or integrity')
        out=ROOT/'snapshots'/'builds'/tag
        if out.exists() or git('tag','-l',tag):
            tag='build-'+v+'-'+stamp
            out=ROOT/'snapshots'/'builds'/tag
    else:
        paths=[Path(folder).resolve()/f for f in OUTPUTS[kind]]
        out=ROOT/'snapshots'/'training'/tag
    meta={'type':kind,'version':v,'archivedUTC':now.isoformat(),'tag':tag,'sha256':{}}
    out.mkdir(parents=True,exist_ok=False)
    for p in paths:
        b=safe(p)
        name=p.name if p.suffix!='.jsonl' else 'loss.json'
        if p.suffix=='.jsonl':b=json.dumps([json.loads(line) for line in b.splitlines() if line.strip()]).encode()
        if p.name=='stats.json':
            x=json.loads(b)
            x.pop('worlds',None)
            b=json.dumps(x,ensure_ascii=False,indent=2).encode()
        if p.name=='summary.json':
            x=json.loads(b);x.pop('sha256',None)
            b=json.dumps(x,ensure_ascii=False,indent=2).encode()
        (out/name).write_bytes(b)
        meta['sha256'][name]=hashlib.sha256(b).hexdigest()
    (out/'manifest.json').write_text(json.dumps(meta,indent=2)+'\n',encoding='utf8')
    return out,tag
def commit(out,tag):
    if git('branch','--show-current')!='main' or git('diff','--cached','--name-only'):raise RuntimeError('Use main with no staged changes')
    sources=[ROOT/x for x in SOURCES if (ROOT/x).is_file()]
    for sub in ('src','tests'):
        sources.extend(p for p in (ROOT/sub).rglob('*') if p.is_file() and (p.suffix=='.java' or p.name in ('fabric.mod.json','craftpilot.mixins.json','pilotcheck.mixins.json','design-other.json','design-palace.json')))
    sources.extend(p for p in ROOT.iterdir() if re.fullmatch(r'(功能进度|使用说明|Qwen验收)-\d+\.\d+\.\d+\.(md|html)|方舟助手-本地持续训练系统总体方案\.(html|md)',p.name))
    manifest=json.loads((out/'manifest.json').read_text('utf8'))
    files=[out/'manifest.json']
    for name,digest in manifest['sha256'].items():
        if Path(name).name!=name or hashlib.sha256(safe(out/name)).hexdigest()!=digest:raise ValueError('Snapshot checksum mismatch')
        files.append(out/name)
    for p in sources:safe(p)
    git('add','-u','--','src','tests')
    git('add','--',*[p.relative_to(ROOT).as_posix() for p in sources+files])
    git('commit','-m','CraftPilot '+tag)
    git('tag',tag)
def push():
    if git('remote','get-url','--push','origin')!=REMOTE or exe('gh','api','repos/'+REPO,'--jq','.visibility')!='private':
        raise RuntimeError('Private destination check failed')
    tags=[t for t in git('tag','--merged','main').splitlines() if re.fullmatch(r'v\d+\.\d+\.\d+|(?:train-(?:basics|policy|player)|build-\d+\.\d+\.\d+)-\d{8}T\d{6}Z-[0-9a-f]{8}',t)]
    exe('git','push','--atomic','origin','main',*['refs/tags/'+t for t in tags],timeout=100)
def run(kind=None,folder=None,local=False):
    if not enabled():raise RuntimeError('Sync disabled')
    import msvcrt
    with (ROOT/'.git'/'craftpilot.lock').open('a+b') as f:
        f.seek(0)
        for attempt in range(160):
            try:msvcrt.locking(f.fileno(),msvcrt.LK_NBLCK,1);break
            except OSError:time.sleep(1)
        else:raise TimeoutError('Sync busy')
        if kind:
            out,tag=snapshot(kind,folder)
            print('Snapshot',tag)
        known=set(git('tag','-l').splitlines())
        for file in sorted((ROOT/'snapshots').glob('*/*/manifest.json'),key=lambda p:p.stat().st_mtime_ns):
            tag=file.parent.name
            if not re.fullmatch(r'[a-zA-Z0-9.-]+',tag):raise ValueError('Bad snapshot name')
            if tag not in known:commit(file.parent,tag)
        if not local:push();print('GitHub sync OK',git('rev-parse','--short','main'))
def after(kind,folder=None):
    if not enabled():return
    try:run(kind,folder)
    except Exception as e:print('GitHub sync incomplete. Retry python github_sync.py',str(e),file=sys.stderr)
if __name__=='__main__':run()
