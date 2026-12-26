"""Package a Fabric nested JAR and its unchanged optional community module, source and notices."""
from pathlib import Path
import json, hashlib, urllib.request, zipfile
from deps import root, cache, cheesecake

def asset(name,url,sha):
    path=cache/name
    data=path.read_bytes() if path.is_file() else urllib.request.urlopen(url,timeout=45).read()
    if hashlib.sha256(data).hexdigest()!=sha:
        raise ValueError("Unexpected archive digest: "+name)
    if not path.exists():path.write_bytes(data)
    return path

def bundle():
    addon=cheesecake()
    src=asset("cheesecake-v0.6.0-source.zip","https://codeload.github.com/0Mattias/cheesecake/zip/refs/tags/v0.6.0",
        "ec2b233ffd0d382aae9e623f281908753131db91dd35d37a3f9b485a1a5e063b")
    gpl=asset("GPL-3.0.txt","https://www.gnu.org/licenses/gpl-3.0.txt",
        "3972dc9744f6499f0f9b2dbf76696f2ae7ad8af9b23dde66d6af86c9dfb36986")
    base=root/"dist"/"CraftPilot-0.7.3+26.2.jar"
    out=base.with_name("CraftPilot-All-0.7.3+26.2.jar")
    with zipfile.ZipFile(base) as core,zipfile.ZipFile(src) as sources,zipfile.ZipFile(out,"w",compression=zipfile.ZIP_DEFLATED) as jar:
        meta=json.loads(core.read("fabric.mod.json"))
        nested="META-INF/jars/"+addon.name
        meta["jars"]=[{"file":nested}]
        meta["depends"]["fabricloader"]=">=0.19.5"
        for entry in core.infolist():
            if entry.filename!="fabric.mod.json":jar.writestr(entry,core.read(entry))
        jar.writestr("fabric.mod.json",json.dumps(meta,ensure_ascii=False).encode())
        jar.write(addon,nested)
        jar.write(src,"META-INF/third-party/"+src.name)
        jar.write(gpl,"META-INF/third-party/GPL-3.0.txt")
        jar.writestr("META-INF/third-party/LGPL-3.0.txt",sources.read("cheesecake-0.6.0/LICENSE"))
        jar.writestr("META-INF/third-party/NOTICE.txt",
            "Cheesecake 0.6.0 by leijurv, Brady and Cheesecake contributors. LGPL-3.0.\n"
            "Unmodified Fabric release and source from https://github.com/0Mattias/cheesecake/releases/tag/v0.6.0\n"
            "To replace it, use the standalone CraftPilot JAR with a compatible separate Cheesecake JAR.\n")
    print(out)
if __name__=="__main__":bundle()
