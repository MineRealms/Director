"""Package both loader jars from Gradle, check the JNI resources, and hash each archive."""
from pathlib import Path
import hashlib, re, struct, zipfile
base=Path(__file__).resolve().parents[1]
version=re.search(r"version = '([^']+)'",(base/'gradle/shared.gradle').read_text()).group(1)
out=base/'dist'/version
out.mkdir(parents=True,exist_ok=True)
docs=['LICENSE','README.md','ROADMAP.md','CLOCK.md','EDITOR.md','GPU.md','REPLAY.md','RESEARCH.md','LIVE.md','ACTORS.md']
def digest(path):return hashlib.sha256(path.read_bytes()).hexdigest()
def verify_native(z):
    root = 'director/native/'
    entries = set()
    for os_name, prefix, extension in [('windows','','dll'),('linux','lib','so'),('macos','lib','dylib')]:
        for arch in ['x86_64','aarch64']:
            arm = arch=='aarch64'
            modules = {'resolve':['NativeResolve_half']}
            if os_name=='linux' or (os_name=='windows' and not arm):
                modules['nv']=['NativeEncoder_'+op for op in ('open','encode','destroy')]
            methods=('open','begin','submit','finish','destroy')
            if os_name=='macos':
                modules['metal']=['MetalBridge_'+op for op in methods]
            elif not arm:
                modules['amf']=['AmfBridge_'+op for op in methods]
            for module, methods in modules.items():
                key = f'{root}{os_name}-{arch}/{prefix}director_{module}.{extension}'
                data = z.read(key)
                assert data==(base/'common/src/main/resources'/key).read_bytes(), key
                if extension=='dll':
                    offset=struct.unpack_from('<I',data,60)[0]
                    assert data[:2]==b'MZ' and data[offset:offset+4]==b'PE\0\0', key
                    assert struct.unpack_from('<H',data,offset+4)[0]==(0xaa64 if arm else 0x8664), key
                elif extension=='so':
                    assert data[:6]==b'\x7fELF\x02\x01', key
                    assert struct.unpack_from('<H',data,18)[0]==(183 if arm else 62), key
                else:
                    assert struct.unpack_from('<II',data)==(0xfeedfacf,0x100000c if arm else 0x1000007), key
                for method in methods:
                    assert ('Java_director_capture_'+method).encode() in data, key
                entries.add(key)
    assert {k for k in z.namelist() if k.startswith(root) and not k.endswith('/')}==entries
def write_bundle(path,entries):
    with zipfile.ZipFile(path,'w',zipfile.ZIP_DEFLATED,compresslevel=6) as z:
        for loc,p in sorted(entries.items()):
            z.write(p,loc)
    with zipfile.ZipFile(path) as z:assert not z.testzip()
binaries={doc:base/doc for doc in docs}
binaries['native/amd/LICENSE-AMF.txt']=base/'native/amd/LICENSE-AMF.txt'
binaries['tools/encode.ps1']=base/'tools/encode.ps1'
binaries['examples/actors/workshop.js']=base/'examples/actors/workshop.js'
example='research/kubejs/client_scripts/director/orbit.js'
binaries[example]=base/example
src=binaries.copy()
for loader in ('forge','neo'):
    folder=base/loader/'build/libs'
    jar,=[p for p in folder.glob(f'director-*-{version}.jar')]
    with zipfile.ZipFile(jar) as z:
        assert z.testzip() is None
        assert z.read('META-INF/LICENSE')==(base/'LICENSE').read_bytes()
        assert z.read('META-INF/LICENSE-AMF.txt')==(base/'native/amd/LICENSE-AMF.txt').read_bytes()
        metadata='mods.toml' if loader=='forge' else 'neoforge.mods.toml'
        assert b'license="MIT"' in z.read('META-INF/'+metadata)
        assert not any(p.endswith('/Probe.class') for p in z.namelist())
        for key in ['director/EditScreen.class','director/replay/ReplayEngine.class','director/clock/RecordingClock.class',
                    'director/capture/GpuMovie.class','director/VehicleCamera.class','director/capture/ExportPlan.class',
                    'director/replay/ReplayMotion.class','director/capture/MetalBridge.class',
                    'director/capture/AmfBridge.class','director/capture/SharedMovie.class',
                    'director/actors/ActorPlayer.class','director/script/ActorScript.class',
                    'director/clock/LiveClock.class','director/capture/LiveMp4.class']:
            assert key in z.namelist()
        assert z.read('director/yuv.comp')==(base/'common/src/main/resources/director/yuv.comp').read_bytes()
        verify_native(z)
    binaries[jar.name]=jar
src['research/verify.ps1']=base/'research/verify.ps1'
for part in ('forge/src','neo/src','common/src','gradle','tests','tools',
             'native/include','native/cross','native/amd/windows','native/amd/linux',
             'research/common','research/forge','research/neo','research/test'):
    for p in (base/part).rglob('*'):
        if 'build' in p.relative_to(base).parts:
            continue
        if p.is_file() and p.suffix not in ['.pyc','.class','.obj','.exe','.pdb','.lib','.exp']:
            src[p.relative_to(base).as_posix()]=p
for part in ('native','native/amd','native/apple'):
    for p in (base/part).iterdir():
        if p.is_file() and p.suffix in ('.md','.txt','.m','.c','.cpp','.h','.py','.sh','.cmd','.ps1'):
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
