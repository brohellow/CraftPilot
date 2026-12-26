"""Run the client in a new isolated world. Only 'wild' uses vanilla worldgen from an empty bag."""
from build import *
import time,uuid
assets=pathlib.Path(sys.argv[1]).resolve(strict=True)
mode=sys.argv[2] if len(sys.argv)>2 else 'wild'
limit=int(sys.argv[3]) if len(sys.argv)>3 else 7200
assert mode in ('lighting','natural','smart','local','wild','workshop','portal','resume','end','frames','recovery','return','water','eye','pool','advisor')
if mode=='resume':
 work=pathlib.Path(sys.argv[4]).resolve(strict=True)
 assert work.parent==cache and work.name.startswith('pilot-sandbox-run-') and (work/'player-id').exists()
else:
 work=cache/('pilot-sandbox-run-'+mode+'-'+str(time.time_ns()))
 work.mkdir()
 (work/'mods').mkdir()
 (work/'player-id').write_text(uuid.uuid4().hex)
mod=dest/'CraftPilot-0.7.3+26.2.jar'
shutil.copyfile(mod,work/'mods'/mod.name)
if mode in ('smart','natural','lighting'):
 from deps import smart_loader
 smart_loader()
 shutil.copy2(cheesecake(),work/'mods')
 cp=str(cache/'smart-loader/*')+';'+ ';'.join(str(p) for p in (cache/'lib').glob('*.jar') if not p.name.startswith(('fabric-loader-','sponge-mixin-','asm-')))
build('tests/smoke','runcheck-'+mode,work/'mods/check.jar','tests/resources',';'+str(mod))
(work/'options.txt').write_text('version:0\nlang:zh_cn\nonboardAccessibility:false\npauseOnLostFocus:false\nrenderDistance:6\nsimulationDistance:5\nmaxFps:50\nmusicVolume:0.0\nsoundCategory_master:0.0\n')
args=[jdk/'java','-Xmx2400m','--enable-native-access=ALL-UNNAMED','-Dpilot.sandbox=true','-Dpilot.backgroundTest=true','-Dpilot.run='+mode,'-Dpilot.limit='+str(limit),'-XX:+UnlockDiagnosticVMOptions','-XX:-UseBASE64Intrinsics','-cp',cp,'net.fabricmc.loader.impl.launch.knot.KnotClient','--gameDir',str(work),'--version','26.2','--assetsDir',assets,'--assetIndex','32','--accessToken','0','--username','PilotTest','--uuid',(work/'player-id').read_text(),'--userType','legacy','--width','960','--height','540']
print(work,flush=True)
logfile=work/(mode+'-'+str(time.time_ns())+'.log')
(work/'STOP').unlink(missing_ok=True)
with logfile.open('wb') as log:
 p=subprocess.Popen(args,cwd=work,stdout=log,stderr=subprocess.STDOUT)
 try:status=p.wait(timeout=180+limit//10)
 except subprocess.TimeoutExpired:p.terminate();status=124
print('Exit',status)
lines=[l for l in logfile.read_text('utf8',errors='replace').splitlines() if 'RUNTEST' in l]
print('\n'.join(lines[-10:]))
assert status==0 and lines and 'FAILED' not in lines[-1]
if mode in ('lighting','natural','smart','local','portal','workshop','frames','recovery','return','water','eye','pool','advisor'):assert 'PASS '+mode in lines[-1]
