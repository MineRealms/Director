"""Check decoded frames from GpuMovieTest. Requires ffmpeg + ffprobe on PATH."""
from pathlib import Path
import json, sys, subprocess
folder=Path(sys.argv[1])
def call(*cmd):
    return subprocess.check_output(cmd)
for pq in [False, True]:
    f=folder/('hdr.mp4' if pq else 'gpu.mp4')
    stats=dict(s.split('=',1) for s in Path(str(f)+'.stats').read_text().splitlines())
    video=json.loads(call('ffprobe','-v','error','-show_streams','-of','json',str(f)))['streams'][0]
    w,h=map(int,stats['output'].split('x'))
    assert (w,h)==(video['width'],video['height'])
    assert video['pix_fmt']==('yuv420p10le' if pq else 'yuv420p')
    assert video['color_transfer']==('smpte2084' if pq else 'bt709')
    assert video['color_space']==('bt2020nc' if pq else 'bt709')
    assert stats['rawReadbackBytes']=='0'
    assert int(stats['compressedBytes'])>0
    def decode(fmt,filters,limit=()):
        return call('ffmpeg','-loglevel','error','-xerror','-i',str(f),'-vf',filters,*limit,'-pix_fmt',fmt,'-f','rawvideo','-')
    if pq:
        def luma(x):
            return int.from_bytes(decode('gray10le',f'extractplanes=y,crop=1:1:{x}:{h//8}',('-frames:v','1')),'little')
        white,highlight=luma(w*5//8),luma(w*7//8)
        assert 550<white<600 and 665<highlight<745,(white,highlight)
        print('PQ 203 and 812 nit samples',white,highlight)
    frames=int(stats['frames'])
    rgb=decode('rgb24','scale=192:108:flags=area')
    assert len(rgb)==192*108*3*frames
    for i in range(frames):
        def pixel(x,y):
            start=((i*108+y)*192+x)*3
            return rgb[start:start+3]
        # Follow the green stripe and reject stale slots and flipped axes.
        x=min(190,i*192//frames+4)
        assert pixel(x,53)[1]>125,(i,x,pixel(x,53))
        x=120 if x<96 else 40
        assert pixel(x,40)[0]>pixel(x,40)[2] and pixel(x,80)[2]>pixel(x,80)[0]
    print(f.name,frames,'frames OK')
assert not (folder/'cancelled.mp4').exists()
