from build import *
import time,uuid
work=cache/('pilot-sandbox-'+str(int(time.time())))
work.mkdir()
(work/'mods').mkdir()
mod=dest/'CraftPilot-0.4.0+26.2.jar'
shutil.copy(mod,work/'mods')
build('tests/smoke','smoke',work/'mods/check.jar','tests/resources',';'+str(mod))
(work/'options.txt').write_text('version:0\nlang:en_us\nonboardAccessibility:false\npauseOnLostFocus:false\nrenderDistance:7\nsimulationDistance:5\nmaxFps:60\nmusicVolume:0.0\nsoundCategory_master:0.0\n')
args=[jdk/'java','-Xmx2400m','--enable-native-access=ALL-UNNAMED','-Dpilot.sandbox=true','-Dpilot.backgroundTest=true','-Dpilot.progression=true','-XX:+UnlockDiagnosticVMOptions','-XX:-UseBASE64Intrinsics','-cp',cp,'net.fabricmc.loader.impl.launch.knot.KnotClient','--gameDir',str(work),'--version','26.2','--assetsDir',sys.argv[1],'--assetIndex','32','--accessToken','0','--username','PilotTest','--uuid',uuid.uuid4().hex,'--userType','legacy','--width','1366','--height','768']
shutil.copy('tests/fixtures/design-palace.json',work/'palace.json')
print(work,flush=True)
with (work/'run.log').open('wb') as log:
 p=subprocess.Popen(args,cwd=work,stdout=log,stderr=subprocess.STDOUT)
 try:status=p.wait(timeout=300)
 except subprocess.TimeoutExpired:p.terminate();status=124
print('Exit',status)
log=(work/'run.log').read_text('utf8',errors='replace')

for line in log.splitlines():
 if 'PLAYTEST' in line and 'step=' not in line:print(line)
assert status==0 and 'PLAYTEST DONE' in log and 'PLAYTEST resumed navigation' in log
args[args.index('-Dpilot.progression=true')]='-Dpilot.reopen=true'
with (work/'reopen.log').open('wb') as stream:
 result=subprocess.run(args,cwd=work,stdout=stream,stderr=subprocess.STDOUT,timeout=140)
second=(work/'reopen.log').read_text('utf8',errors='replace')
assert result.returncode==0 and 'REOPEN persisted project=' in second and 'REOPEN status=记忆复用成功' in second
print('PASS: new JVM restored the project and skill')

