import pathlib,subprocess,shutil,sys,os
from deps import root,cache,prepare,cheesecake
os.chdir(root)
dest=root/'dist'
dest.mkdir(exist_ok=True)
jdk=pathlib.Path(os.environ.get('JAVA_HOME',''))/'bin'
if not (jdk/'javac.exe').is_file():
 jdk=next(pathlib.Path('C:/Program Files/Java').glob('jdk-25*/bin'))
cp=str(cache/'lib/*')
def build(src,out,name,resources=None,extra=''):
 d=cache/out
 if d.exists():shutil.rmtree(d)
 d.mkdir()
 if resources:shutil.copytree(resources,d,dirs_exist_ok=True)
 if str(src)=='src/main/java':
  import zipfile
  with zipfile.ZipFile(cache/'lib/minecraft-26.2.jar') as game:
   ids=sorted(x for x in game.namelist() if x.startswith('data/minecraft/recipe/') and x.endswith('.json'))
   if not ids:raise RuntimeError("missing Minecraft recipe resources")
   (d/'craftpilot-recipe-paths.txt').write_text(chr(10).join(ids),encoding='utf8')
   print('Recipe paths',len(ids))
 subprocess.run([jdk/'javac','--release','25','-proc:none','-encoding','UTF-8','-cp',cp+extra,'-d',d,*pathlib.Path(src).rglob('*.java')],check=True)
 subprocess.run([jdk/'jar','--create','--file',name,'-C',d,'.'],check=True)
 return name
if __name__=='__main__':
 prepare(True)
 mod=build('src/main/java','classes',dest/'CraftPilot-0.7.6+26.2.jar','src/main/resources',';'+str(cheesecake()))
 print(mod)
 if '--test' in sys.argv:
  build('tests/unit','unit',cache/'tests.jar',extra=';'+str(mod))
  subprocess.run([jdk/'java','-ea','-cp',cp+';'+str(mod)+';'+str(cache/'tests.jar'),'cn.craftpilot.Check'],check=True)
 from github_sync import after
 after('build')
