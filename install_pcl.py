"""Create a new, isolated PCL version next to an existing vanilla 26.2. Never replace a version."""
from pathlib import Path
from deps import root,cache,prepare,cheesecake,smart_loader
import sys,hashlib,json,shutil
mc=Path(sys.argv[1]).resolve(strict=True)
name='26.2-CraftPilot-Smart'
target=mc/'versions'/name
if target.exists():raise SystemExit('Version already exists; refusing to overwrite')
prepare(True)
engine=cheesecake()
vanilla=mc/'versions'/'26.2'
client=vanilla/'26.2.jar'
config=json.loads((vanilla/'26.2.json').read_text('utf-8-sig'))
loader=smart_loader()
assert config['mainClass']=='net.minecraft.client.main.Main'
assert hashlib.sha1(client.read_bytes()).hexdigest()==json.loads((cache/'26.2.json').read_bytes())['downloads']['client']['sha1']
for lib in loader['libraries']:
    g,n,v=lib['name'].split(':')
    file=n+'-'+v+'.jar'
    folder=mc/'libraries'/g.replace('.','/')/n/v
    source=cache/'smart-loader'/file
    folder.mkdir(parents=True,exist_ok=True)
    path=folder/file
    if not path.exists():
        with path.open('xb') as f:f.write(source.read_bytes())
    if path.read_bytes()!=source.read_bytes():raise ValueError('Library conflict: '+file)
config.update(id=name,clientVersion='26.2',mainClass=loader['mainClass'],libraries=loader['libraries']+config['libraries'])
config['arguments']['jvm']=loader['arguments']['jvm']+config['arguments']['jvm']
target.mkdir()
for d in ['PCL','config','mods']:(target/d).mkdir()
(target/'PCL'/'Setup.ini').write_text('VersionArgumentIndieV2:True\n','utf8')
(target/(name+'.json')).write_text(json.dumps(config,ensure_ascii=False,indent=2),'utf8')
shutil.copyfile(client,target/(name+'.jar'))
mod=root/'dist'/'CraftPilot-0.5.1+26.2.jar'
shutil.copy2(mod,target/'mods'/mod.name)
shutil.copy2(engine,target/'mods'/engine.name)
(target/'config'/'craftpilot.json').write_text(json.dumps(dict(endpoint='http://127.0.0.1:11434/api/chat',model='qwen3:8b',keyEnv='CRAFTPILOT_API_KEY',maxSteps=16),indent=2),'utf8')
print('Created',target)
