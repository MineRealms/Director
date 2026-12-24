package director;

import director.editor.EditProject;
import director.editor.EditProject.Clip;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

import java.util.*;
import java.util.function.UnaryOperator;
import static director.Studio.player;
import static director.ProjectCommands.*;

/** A camera timeline drawn over the live view. Dragging previews one pending edit.
 * Only a committed operation changes the immutable project and its undo history. */
final class EditScreen extends Screen {
    private static final int TEXT=0xffe2edf8, INFO=0xff9dacbc, TEAL=0xff67e6d9, GOLD=0xffffc278;
    private static final int[] ACCENT={0xff57e1c2,0xff7fbaff,0xffc6a1ff,0xffffb27a};
    private static final int[] FILL={0xff195e59,0xff235182,0xff664a82,0xff854a38};
    private static final int ROW=17;
    private static final String[] OUTPUT={"auto","gpu","hdr","preview","cpu","amf","vaapi","videotoolbox","nvenc","qsv","metal","amf_gpu"};
    private int mode;
    private final List<Hit> buttons=new ArrayList<>();
    private final List<String> saved=new ArrayList<>();
    private int x,y,w,first,span,rows,mx,my,selected=-1,lane=1,source,fps=30;
    private double cursor,offset,window=12;
    private int zoom=1;
    private boolean scrub,resume;
    private String hint;
    private Clip drag,ghost;
    private double grab;
    private int edge;
    private record Hit(int x,int y,int width,int height,Runnable action) {
        boolean has(double a,double b) { return a>=x && a<x+width && b>=y && b<y+height; }
    }
    EditScreen() {
        super(Component.literal("导演 · 剪辑"));
        run(() -> saved.addAll(files().list()));
    }
    @Override public boolean isPauseScreen() { return false; }
    private boolean playing() { return player.active()!=null && player.active().id().equals(draft().id()); }
    private static String fmt(double time) { return String.format(Locale.ROOT,"%.2f",time); }
    private int px(double t) { return first+(int)Math.round((t-offset)*span/window); }
    private double time(double px) { return Math.max(0,offset+(px-first)*window/span); }
    private int row(int track) { return rows+(4-track)*ROW; }
    private int trackAt(double py) { return Math.min(4,Math.max(1,4-(int)Math.floor((py-rows)/ROW))); }
    private double snap(double t) { return hasShiftDown()?t:Math.round(t*fps)/(double)fps; }
    private Clip current() {
        return selected>=0 && selected<draft().clips().size() ? draft().clips().get(selected) : null;
    }

    private void seek(double t) {
        cursor=Math.min(draft().duration(),Math.max(0,t));
        run(() -> {
            if (player.find(draft().id())==null) return;
            if (!playing()) Studio.start(draft().id(),null);
            player.pause(true,System.nanoTime());
            player.seek(cursor,System.nanoTime());
        });
    }
    private void toggle() {
        run(() -> {
            if (!playing()) {
                Studio.start(draft().id(),null);
                player.seek(cursor<draft().duration()?cursor:0,System.nanoTime());
            } else player.pause(!player.paused(),System.nanoTime());
        });
    }
    private void select(int i) {
        selected=i;
        if (current()!=null) lane=current().track();
    }
    private void edit(UnaryOperator<Clip> operation) {
        run(() -> {
            if (current()==null) throw new IllegalStateException("请先选中片段");
            change(draft().change(selected,operation));
            if (current()==null) selected=-1;
        });
    }
    private void split() {
        run(() -> {
            if (current()==null) throw new IllegalStateException("请先选中片段");
            change(draft().split(selected,cursor));
            select(selected+1);
        });
    }
    private void history(boolean redo) {
        run(() -> {
            if (playing()) Studio.stop();
            player.history(redo);
            selected=-1;
            cursor=Math.min(cursor,draft().duration());
            if (cursor>0) seek(cursor);
        });
    }
    private void startExport() {
        run(() -> {
            Studio.export(draft().id(),fps,OUTPUT[mode]);
            onClose();
        });
    }
    private void cycleProject() {
        run(() -> {
            if (saved.isEmpty()) throw new IllegalStateException("尚无工程，请先保存");
            open(saved.get((saved.indexOf(draft().name())+1)%saved.size()));
            selected=-1;
            zoom=1;
            cursor=offset=0;
        });
    }
    private void zoom(int step) {
        zoom=Math.max(1,Math.min(128,step>0?zoom*2:zoom/2));
        offset=Math.max(0,cursor-Math.max(2,draft().duration())/(2*zoom));
    }

    private void draw(GuiGraphics g,String text,int x,int y,int color,int max) {
        if (max>0) g.drawString(font,font.plainSubstrByWidth(text,max),x,y,color,false);
    }
    private void button(GuiGraphics g,int x,int y,int width,String text,String help,boolean active,Runnable action) {
        Hit h=new Hit(x,y,width,15,action);
        buttons.add(h);
        boolean hover=h.has(mx,my);
        if (hover) hint=help;
        g.fill(x,y,x+width,y+15,hover?0xff325062:active?0xff19403f:0xff1d2c3a);
        String label=font.plainSubstrByWidth(text,width-2);
        draw(g,label,x+(width-font.width(label))/2,y+3,active?TEAL:TEXT,width);
    }
    private void slot(GuiGraphics g,int i,int total,int line,String label,String help,boolean active,Runnable action) {
        int a=x+7+(w-12)*i/total;
        int b=x+7+(w-12)*(i+1)/total;
        button(g,a,line,b-a-2,label,help,active,action);
    }

    @Override public void render(GuiGraphics g,int mouseX,int mouseY,float delta) {
        if (player.project()==null) { onClose(); return; }
        Studio.panelPreview(g);
        mx=mouseX;
        my=mouseY;
        hint=null;
        buttons.clear();
        w=Math.min(800,width-10);
        x=(width-w)/2;
        y=height-182;
        first=x+37;
        span=w-45;
        rows=y+57;
        EditProject p=draft();
        boolean active=playing();
        if (active) cursor=player.time();
        cursor=Math.min(cursor,p.duration());
        double extent=Math.max(2,p.duration());
        window=extent/zoom;
        if (active && !player.paused() && (cursor<offset || cursor>=offset+window)) offset=cursor;
        offset=Math.max(0,Math.min(extent-window,offset));
        g.fill(x,y,x+w,y+177,0xf00c151f);
        g.fill(x,y,x+w,y+1,0xff335263);
        g.fill(x,y,x+55,y+2,TEAL);
        var sources=List.copyOf(player.sources());
        if (sources.isEmpty()) return;
        source=Math.floorMod(source,sources.size());
        String name=sources.get(source);
        draw(g,"剪辑 / "+p.name()+(player.dirtyProject()?" *":""),x+8,y+8,TEAL,w-210);
        String tc=fmt(cursor)+" / "+fmt(p.duration())+" s";
        draw(g,tc,x+w-12-font.width(tc),y+8,TEXT,w-14);
        button(g,x+w-200,y+4,29,"打开","轮换已保存工程。命令可按名称打开",false,this::cycleProject);
        button(g,x+w-168,y+4,29,"保存","保存工程，Ctrl+S",player.dirtyProject(),this::saveHere);
        button(g,x+w-136,y+4,29,"返回","回到机位面板",false,() -> Minecraft.getInstance().setScreen(new DirectorScreen()));
        int left=x+7;
        int a=Math.max(56,w-242);
        button(g,left,y+23,17,"<","上一个素材",false,() -> source--);
        draw(g,name,left+21,y+26,TEXT,a-1);
        button(g,left+21+a,y+23,17,">","下一个素材",false,() -> source++);
        button(g,left+41+a,y+23,48,"+ V"+lane,"在所选轨道末尾追加当前素材",true,() -> run(() -> {
            append(name,lane);
            select(draft().clips().size()-1);
        }));
        button(g,left+92+a,y+23,30,active&&!player.paused()?"暂停":"播放","空格 播放或暂停",active,this::toggle);
        button(g,left+125+a,y+23,30,"停止","停止并回到时间轴开头",false,() -> {Studio.stop();cursor=offset=0;});
        button(g,left+158+a,y+23,19,"−","缩小时间轴",false,() -> zoom(-1));
        button(g,left+180+a,y+23,19,"+","以播放头为中心放大",false,() -> zoom(1));
        button(g,left+202+a,y+23,27,"适合","显示整个工程",false,() -> {zoom=1;offset=0;});
        for (int i=0;i<=8;i++) {
            int px=first+span*i/8;
            g.fill(px,rows-4,px+1,rows+4*ROW,0xff385063);
            if (i%2==0 && i<8) draw(g,fmt(offset+i*window/8),px+1,rows-14,INFO,span/4-1);
        }
        for (int tr=1;tr<=4;tr++) {
            int track=tr;
            int py=row(track);
            g.fill(first,py,first+span,py+ROW-1,track==lane?0xcc233b46:0xbb192632);
            button(g,x+7,py,26,(p.muted(track)?"×":"V")+track,"选中轨道，按 M 切换静音",lane==track,() -> lane=track);
        }
        for (int i=0;i<p.clips().size();i++) {
            Clip c=p.clips().get(i);
            clip(g,c,i,false);
        }
        if (ghost!=null) clip(g,ghost,selected,true);
        int head=px(cursor);
        if (head>=first && head<=first+span) {
            g.fill(head,rows-6,head+1,rows+4*ROW,GOLD);
            g.fill(head-2,rows-6,head+3,rows-4,GOLD);
        }
        int line=y+127;
        slot(g,0,10,line,"分割","在播放头切开片段，S",false,this::split);
        slot(g,1,10,line,"移除","删除所选片段，Delete",false,() -> edit(c -> null));
        slot(g,2,10,line,"倒放","调换素材入点与出点",current()!=null&&current().out()<current().in(),() -> edit(Clip::reverse));
        slot(g,3,10,line,"变速","切换匀速、加速、减速。精调可用 speed 指令",current()!=null&&current().ramp()!=0,() ->
                edit(c -> c.speed(c.length(),c.ramp()==0?.8:c.ramp()>0?-.8:0)));
        slot(g,4,10,line,"过渡","上下轨间平滑变换相机，最多半秒",current()!=null&&(current().fadeIn()+current().fadeOut()>0),
                () -> edit(c -> {double f=c.fadeIn()+c.fadeOut()>0?0:Math.min(.5,c.length()/3);return c.blend(f,f);}));
        slot(g,5,10,line,"静音","切换 V"+lane+" 可见性，M",p.muted(lane),() -> run(() -> mute(lane)));
        slot(g,6,10,line,"撤销","撤销上次剪辑，Ctrl+Z",false,() -> history(false));
        slot(g,7,10,line,"重做","重做上次剪辑，Ctrl+Y",false,() -> history(true));
        slot(g,8,10,line,Integer.toString(fps),"切换输出帧率和吸附网格",false,() -> fps=fps==30?60:fps==60?24:30);
        String outputLabel=switch(OUTPUT[mode]){
            case "auto" -> "导出";
            case "videotoolbox" -> "VT";
            case "amf_gpu" -> "AMF直";
            default -> OUTPUT[mode].toUpperCase(Locale.ROOT);
        };
        slot(g,9,10,line,outputLabel,
                "输出 MP4 · "+OUTPUT[mode]+"   G 切换模式",true,this::startExport);
        Clip sel=ghost==null?current():ghost;
        String desc=sel==null ? "拖动片段换位或换轨，拖边缘裁剪，Ctrl 拖右侧变速" :
                "#"+(selected+1)+"  "+sel.shot()+"  "+fmt(sel.at())+"–"+fmt(sel.end())+" s   素材 "+fmt(sel.in())+" → "+fmt(sel.out())+"   曲线 "+fmt(sel.ramp());
        draw(g,desc,x+8,y+147,TEXT,w-16);
        String caption=!Studio.notice().isEmpty()?Studio.notice():hint!=null?hint:"拖动刻度定位   Shift 解除吸附   ← → 逐帧   G 编码   Esc 收起";
        draw(g,caption,x+8,y+161,INFO,w-16);
    }

    private void saveHere() {
        run(() -> {
            save(draft().name());
            if (!saved.contains(draft().name())) saved.add(draft().name());
        });
    }

    private void clip(GuiGraphics g,Clip c,int i,boolean preview) {
        int py=row(c.track()), a=Math.max(first,px(c.at())), b=Math.min(first+span,px(c.end()));
        if (a>=b) return;
        int color=preview?GOLD:ACCENT[c.track()-1];
        g.fill(a,py,b,py+15,draft().muted(c.track())?0xff273039:FILL[c.track()-1]);
        g.fill(a,py,b,py+1,color);
        if (selected==i) {
            g.fill(a,py+14,b,py+15,GOLD);
            g.fill(a,py,a+1,py+15,GOLD);
            g.fill(b-1,py,b,py+15,GOLD);
        }
        int enter=Math.min(b,px(c.at()+c.fadeIn())), exit=Math.max(a,px(c.end()-c.fadeOut()));
        if (enter>a) g.fill(a,py+12,enter,py+14,color);
        if (exit<b) g.fill(exit,py+12,b,py+14,color);
        draw(g,(i+1)+" "+c.shot()+(c.ramp()==0?"":c.ramp()>0?" +":" -"),a+3,py+3,TEXT,b-a-5);
        if (mx>=a && mx<b && my>=py && my<py+15) hint="拖动移动、拖边缘裁剪、Ctrl 拖右侧改变时长";
    }

    @Override public boolean mouseClicked(double px,double py,int key) {
        if (key!=0) return false;
        for (Hit hit : buttons) if (hit.has(px,py)) { hit.action.run(); return true; }
        if (px<first || px>first+span || py<rows-16 || py>=rows+4*ROW) return false;
        if (py>=rows) {
            lane=trackAt(py);
            for (int i=0;i<draft().clips().size();i++) {
                Clip c=draft().clips().get(i);
                if (c.track()!=lane || px<px(c.at()) || px>=px(c.end())) continue;
                select(i);
                drag=c;
                grab=time(px)-c.at();
                double threshold=Math.min(4,(px(c.end())-px(c.at()))*.23);
                edge=px-px(c.at())<threshold?-1:px(c.end())-px<threshold?1:0;
                return true;
            }
            selected=-1;
        }
        resume=playing()&&!player.paused();
        scrub=true;
        seek(snap(time(px)));
        return true;
    }

    @Override public boolean mouseDragged(double px,double py,int key,double dx,double dy) {
        if (scrub) { seek(snap(time(px))); return true; }
        if (drag==null) return false;
        double t=snap(time(px));
        try {
            if (edge==0) ghost=drag.move(trackAt(py),snap(Math.max(0,time(px)-grab)));
            else if (edge<0) ghost=drag.crop(Math.max(t,drag.at()),drag.end());
            else if (hasControlDown()) ghost=drag.speed(t-drag.at(),drag.ramp());
            else ghost=drag.crop(drag.at(),Math.min(t,drag.end()));
        } catch (IllegalArgumentException invalid) { ghost=null; }
        return true;
    }

    @Override public boolean mouseReleased(double x,double y,int key) {
        if (scrub) {
            scrub=false;
            if (resume && playing()) player.pause(false,System.nanoTime());
            return true;
        }
        if (drag==null) return false;
        if (ghost!=null && current()==drag) {
            edit(old -> ghost);
            select(selected);
        }
        ghost=drag=null;
        return true;
    }

    @Override public boolean keyPressed(int key,int scan,int mods) {
        if (DirectorMod.Keys.PANEL.matches(key,scan)) { onClose(); return true; }
        if (DirectorMod.Keys.STOP.matches(key,scan)) { Studio.stop(); cursor=0; return true; }
        if (hasControlDown()) {
            if (key==GLFW.GLFW_KEY_Z) { history(false); return true; }
            if (key==GLFW.GLFW_KEY_Y) { history(true); return true; }
            if (key==GLFW.GLFW_KEY_S) { saveHere(); return true; }
        }
        switch (key) {
            case GLFW.GLFW_KEY_LEFT, GLFW.GLFW_KEY_RIGHT -> {
                seek((Math.round(cursor*fps)+(key==GLFW.GLFW_KEY_LEFT?-1:1))/(double)fps);
                offset=Math.max(0,cursor-window/2);
            }
            case GLFW.GLFW_KEY_SPACE -> toggle();
            case GLFW.GLFW_KEY_S -> split();
            case GLFW.GLFW_KEY_DELETE -> edit(c -> null);
            case GLFW.GLFW_KEY_M -> run(() -> mute(lane));
            case GLFW.GLFW_KEY_G -> mode=(mode+1)%OUTPUT.length;
            case GLFW.GLFW_KEY_PAGE_UP -> offset=Math.max(0,offset-window);
            case GLFW.GLFW_KEY_PAGE_DOWN -> offset+=window;
            default -> { return super.keyPressed(key,scan,mods); }
        }
        return true;
    }
}
