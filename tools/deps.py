import hashlib,json,pathlib,urllib.request as req,concurrent.futures as cf,time,sys,os
root=pathlib.Path(__file__).resolve().parents[1]
cache=root/'.build'
cache.mkdir(exist_ok=True)
def cheesecake():
 # Optional at runtime. Keep this out of lib/* so the stock-client tests stay independent.
 name='cheesecake-0.6.0.jar'
 path=cache/name
 digest='18d4bfbcc5222398f88a147d88e5f23553548319885bcd8df0073f13ebb4bfbc'
 if not path.exists() or hashlib.sha256(path.read_bytes()).hexdigest()!=digest:
  url='https://github.com/0Mattias/cheesecake/releases/download/v0.6.0/'+name
  data=req.urlopen(url,timeout=60).read()
  if hashlib.sha256(data).hexdigest()!=digest:raise ValueError('Cheesecake SHA-256 mismatch')
  path.write_bytes(data)
 return path
def fetch(url,name,sha=None):
 p=cache/name
 for n in range(4):
  try:
   if p.is_file() and (not sha or hashlib.sha1(p.read_bytes()).hexdigest()==sha):return p
   b=req.urlopen(url,timeout=50).read()
   if sha and hashlib.sha1(b).hexdigest()!=sha:raise ValueError(('checksum',len(b)))
   p.parent.mkdir(exist_ok=True,parents=True);p.write_bytes(b);return p
  except Exception as e:
   if n==3:raise RuntimeError((name,str(e)))
   time.sleep(1+n)
def smart_loader():
 # Separate from the 0.19.3 profile used for the original standalone client.
 profile=json.loads(fetch('https://meta.fabricmc.net/v2/versions/loader/26.2/0.19.5/profile/json','fabric-smart.json').read_bytes())
 for lib in profile['libraries']:
  g,n,v=lib['name'].split(':')
  file=n+'-'+v+'.jar'
  url=lib['url']+g.replace('.','/')+'/'+n+'/'+v+'/'+file
  fetch(url,'smart-loader/'+file,lib.get('sha1'))
 return profile
def prepare(full=False):
 cfg=json.loads(fetch('https://piston-meta.mojang.com/v1/packages/fee09fdb5a5345b3299abdf8c3bf3510ecbb145a/26.2.json','26.2.json','fee09fdb5a5345b3299abdf8c3bf3510ecbb145a').read_bytes())
 profile=json.loads(fetch('https://meta.fabricmc.net/v2/versions/loader/26.2/0.19.3/profile/json','fabric.json').read_bytes())
 client=cfg['downloads']['client']
 jobs=[(client['url'],'lib/minecraft-26.2.jar',client['sha1'])]
 for a in profile['libraries']:
  g,n,v=a['name'].split(':'); file=n+'-'+v+'.jar';jobs.append((a['url']+g.replace('.','/')+'/'+n+'/'+v+'/'+file,'lib/'+file,a.get('sha1')))
 for a in cfg['libraries']:
  if 'rules' in a and not any(r.get('os',{}).get('name','windows')=='windows' and r['action']=='allow' for r in a['rules']):continue
  s=a['downloads'].get('artifact')
  if not s or ('natives-' in s['path'] and 'natives-windows.jar' not in s['path']):continue
  if full or any(x in a['name'] for x in ('brigadier','gson','joml','lwjgl','slf4j','datafixerupper','guava','authlib','fastutil','netty','jspecify')):
   jobs.append((s['url'],'lib/'+s['path'].split('/')[-1],s['sha1']))
 with cf.ThreadPoolExecutor(12) as pool:
  res=[pool.submit(fetch,*a) for a in jobs]
  for f in cf.as_completed(res):
   if f.exception():print(f.exception(),flush=True)
  for f in res:f.result()
 print('Ready',len(jobs))
if __name__=='__main__':prepare('--full' in sys.argv)
