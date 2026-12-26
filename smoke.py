from build import *
import time,uuid
work=cache/('pilot-sandbox-'+str(int(time.time())))
work.mkdir()
(work/'mods').mkdir()
mod=dest/'CraftPilot-0.7.2+26.2.jar'
shutil.copy(mod,work/'mods')
build('tests/smoke','smoke',work/'mods/check.jar','tests/resources',';'+str(mod))
(work/'options.txt').write_text('version:0\nlang:en_us\nonboardAccessibility:false\npauseOnLostFocus:false\nrenderDistance:3\nsimulationDistance:5\nmaxFps:60\nmusicVolume:0.0\nsoundCategory_master:0.0\n')
args=[jdk/'java','-Xmx2400m','--enable-native-access=ALL-UNNAMED','-Dpilot.sandbox=true','-Dpilot.backgroundTest=true','-XX:+UnlockDiagnosticVMOptions','-XX:-UseBASE64Intrinsics','-cp',cp,'net.fabricmc.loader.impl.launch.knot.KnotClient','--gameDir',str(work),'--version','26.2','--assetsDir',sys.argv[1],'--assetIndex','32','--accessToken','0','--username','PilotTest','--uuid',uuid.uuid4().hex,'--userType','legacy','--width','860','--height','500']
print(work,flush=True)
with (work/'run.log').open('wb') as log:
 p=subprocess.Popen(args,cwd=work,stdout=log,stderr=subprocess.STDOUT)
 try:status=p.wait(timeout=180)
 except subprocess.TimeoutExpired:p.terminate();status=124
print('Exit',status)
log=(work/'run.log').read_text('utf8',errors='replace')
import re
m=re.search(r'SMOKE moved=([0-9.]+)',log)
assert status==0 and m and 1.8<float(m[1])<2.5
assert 'SMOKE count=55 ' in log and 'SMOKE survival=true before=minecraft:oak_log' in log
assert 'SMOKE after=minecraft:air' in log and 'SMOKE exploration=minecraft:air' in log
assert 'SMOKE exploration=minecraft:air status=探索完成' in log
print('PASS real client, movement, hut, survival mining, autonomous log selection')

