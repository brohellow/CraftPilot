from pathlib import Path
import uuid,hashlib,json,gzip,zipfile,shutil,sys
def idof(p):
    return str(uuid.UUID(bytes=hashlib.md5((str(p.resolve())+'|minecraft:overworld|24128').encode('utf8')).digest(),version=3))
def package(test,output):
    source=test/'saves/PilotTest'
    lib=test/'CraftPilotMemory/projects'/idof(source)
    assert len(list(lib.glob('*/blueprint.json')))==2
    with zipfile.ZipFile(output,'w',zipfile.ZIP_DEFLATED) as z:
        for f in source.rglob('*'):
            rel=f.relative_to(source)
            if not f.is_file() or 'players' in rel.parts or f.name in ['session.lock','level.dat_old']:continue
            data=f.read_bytes()
            if f.name=='level.dat':
                unzipped=gzip.decompress(data)
                tag=b'LevelName\x00\x0aPilot Test'
                assert unzipped.count(tag)==1
                title='方舟演示 · 皇宫与天文馆'.encode('utf8')
                data=gzip.compress(unzipped.replace(tag,b'LevelName'+len(title).to_bytes(2,'big')+title))
            z.writestr('CraftPilot-Gallery/'+rel.as_posix(),data)
    with zipfile.ZipFile(output) as z:assert z.testzip() is None
    demos=output.parent/'Gallery-Blueprints'
    demos.mkdir(exist_ok=True)
    for f in lib.glob('*/blueprint.json'):
        obj=json.loads(f.read_bytes())
        assert json.loads((f.parent/'progress.json').read_bytes())['complete']
        name='palace' if '皇宫' in obj['request'] else 'observatory'
        (demos/(name+'.json')).write_text(obj['raw'],'utf8')
        shutil.copyfile(f.parent/'materials.json',demos/(name+'-materials.json'))
    return lib
def unpack(game,output,lib):
    dest=game/'saves/CraftPilot-Gallery'
    memory=game/'CraftPilotMemory/projects'/idof(dest)
    if dest.exists() or memory.exists():raise RuntimeError('Demo would overwrite existing data')
    (game/'saves').mkdir(parents=True,exist_ok=True)
    with zipfile.ZipFile(output) as z:
        for member in z.namelist():
            if not (game/'saves'/member).resolve().is_relative_to(dest.resolve()):raise ValueError(member)
        z.extractall(game/'saves')
    shutil.copytree(lib,memory)
    for f in memory.glob('*/blueprint.json'):
        o=json.loads(f.read_bytes());o['world']=idof(dest)
        f.write_text(json.dumps(o,indent=2,ensure_ascii=False),'utf8')
    (game/'CraftPilotMemory/lessons').mkdir(exist_ok=True)
    print('Gallery added',idof(dest))
if __name__=='__main__':
    test=Path(sys.argv[1])
    out=Path('dist/CraftPilot-0.4.0-Gallery.zip')
    lib=package(test,out)
    if len(sys.argv)>2:unpack(Path(sys.argv[2]),out,lib)
