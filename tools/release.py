"""Package both loader jars from Gradle, check the JNI resources, and hash each archive."""
from pathlib import Path
import hashlib, re, zipfile
base=Path(__file__).resolve().parents[1]
version=re.search(r"version = '([^']+)'",(base/'gradle/shared.gradle').read_text()).group(1)
out=base/'dist'/version
out.mkdir(parents=True,exist_ok=True)
docs=['LICENSE','README.md','ROADMAP.md','CLOCK.md','EDITOR.md','GPU.md','REPLAY.md','RESEARCH.md']
def digest(path):return hashlib.sha256(path.read_bytes()).hexdigest()
def write_bundle(path,entries):
    with zipfile.ZipFile(path,'w',zipfile.ZIP_DEFLATED,compresslevel=6) as z:
        for loc,p in sorted(entries.items()):
            z.write(p,loc)
    with zipfile.ZipFile(path) as z:assert not z.testzip()
binaries={doc:base/doc for doc in docs}
binaries['tools/encode.ps1']=base/'tools/encode.ps1'
example='research/kubejs/client_scripts/director/orbit.js'
binaries[example]=base/example
src=binaries.copy()
for loader in ('forge','neo'):
    folder=base/loader/'build/libs'
    jar,=[p for p in folder.glob(f'director-*-{version}.jar')]
    with zipfile.ZipFile(jar) as z:
        assert z.testzip() is None
        assert z.read('META-INF/LICENSE')==(base/'LICENSE').read_bytes()
        metadata='mods.toml' if loader=='forge' else 'neoforge.mods.toml'
        assert b'license="MIT"' in z.read('META-INF/'+metadata)
        assert not any(p.endswith('/Probe.class') for p in z.namelist())
        for key in ['director/EditScreen.class','director/replay/ReplayEngine.class','director/clock/RecordingClock.class',
                    'director/capture/GpuMovie.class','director/VehicleCamera.class','director/capture/ExportPlan.class',
                    'director/replay/ReplayMotion.class']:
            assert key in z.namelist()
        for key in ['yuv.comp','native/windows-x86_64/director_nv.dll','native/linux-x86_64/libdirector_nv.so']:
            data=z.read('director/'+key)
            assert data==(base/'common/src/main/resources/director'/key).read_bytes()
            if key.startswith('native/'):
                for op in ['open','encode','destroy']:
                    assert ('Java_director_capture_NativeEncoder_'+op).encode() in data
    binaries[jar.name]=jar
src['research/verify.ps1']=base/'research/verify.ps1'
for part in ('forge/src','neo/src','common/src','gradle','tests','tools','native',
             'research/common','research/forge','research/neo','research/test'):
    for p in (base/part).rglob('*'):
        if p.is_file() and p.suffix not in ['.pyc','.class','.obj','.exe','.pdb','.lib','.exp']:
            src[p.relative_to(base).as_posix()]=p
for sub in ['','forge','neo']:
    for p in (base/sub).iterdir():
        if p.is_file() and (p.name.startswith('gradlew') or p.suffix in ['.gradle','.properties','.kts'] or p.name=='.gitignore'):
            src[p.relative_to(base).as_posix()]=p
dist=out/f'Director-{version}.zip'
source=out/f'Director-{version}-src.zip'
write_bundle(dist,binaries)
write_bundle(source,src)
with (out/'SHA256SUMS.txt').open('w',encoding='utf8') as fp:
    for item in [dist,source,*[p for p in binaries.values() if p.suffix=='.jar']]:
        print(digest(item),item.name,file=fp)
print(out)
