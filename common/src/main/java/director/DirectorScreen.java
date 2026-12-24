package director;

import director.timeline.Shot;
import director.script.ScriptWatch.Source;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

import static director.Studio.player;

/** A non-pausing, transparent transport panel. Closing it leaves playback running. */
final class DirectorScreen extends Screen {
    private static final int CYAN = 0xff6de4df, TEXT = 0xffe6eff5, FAINT = 0xff9eafbf;
    private final List<Button> buttons = new ArrayList<>();
    private String selected = player.active() == null ? "reveal" : player.active().id();
    private boolean scrub, wasPlaying;
    private String hover;
    private int left, top, length;
    private record Button(int x, int y, int w, Runnable action) {
        boolean inside(double mx, double my) { return mx >= x && mx < x+w && my >= y && my < y+18; }
    }

    DirectorScreen() { super(Component.literal("导演")); }
    @Override public boolean isPauseScreen() { return false; }

    private void select(int step) {
        var ids = new ArrayList<>(player.ids());
        if (ids.isEmpty()) return;
        Studio.stop();
        selected = ids.get(Math.floorMod(ids.indexOf(selected) + step, ids.size()));
    }

    private void toggle() {
        Studio.attempt(() -> {
            if (player.active() == null) Studio.start(selected, null);
            else player.pause(!player.paused(), System.nanoTime());
        });
    }

    private void button(GuiGraphics g, int x, int y, int w, int mx, int my, String label, String tip,
                        boolean on, Runnable action) {
        var b = new Button(x,y,w,action);
        buttons.add(b);
        boolean over = b.inside(mx,my);
        if (over) hover = tip;
        g.fill(x,y,x+w,y+18,over ? 0xff345365 : on ? 0xff20484c : 0xff1c2936);
        if (on || over) g.fill(x,y+17,x+w,y+18,CYAN);
        g.drawString(font,label,x+(w-font.width(label))/2,y+5,on ? CYAN : TEXT,false);
    }

    private static String seconds(double t) { return String.format(Locale.ROOT, "%05.2f", t); }
    private void draw(GuiGraphics g, String s, int x, int y, int color) { g.drawString(font,s,x,y,color,false); }

    @Override public void render(GuiGraphics g, int mx, int my, float delta) {
        Studio.panelPreview(g);
        buttons.clear();
        hover = null;
        int w = Math.min(540,width-12);
        int x = (width-w)/2, y = height-114;
        left = x+10;
        top = y+46;
        length = w-20;
        Shot shot = player.find(selected);
        if (shot == null && !player.ids().isEmpty()) {
            selected = player.ids().iterator().next();
            shot = player.find(selected);
        }
        boolean active = player.active() != null;
        g.fill(x,y,x+w,y+108,0xee0c141f);
        g.fill(x,y,x+w,y+1,0xff3c5969);
        g.fill(x,y,x+40,y+2,CYAN);
        draw(g,"导演",left,y+11,CYAN);
        draw(g,"/  " + font.plainSubstrByWidth(selected,Math.max(30,w-212)),left+27,y+11,TEXT);
        button(g,x+w-164,y+6,18,mx,my,"<","上一个镜头",false,() -> select(-1));
        button(g,x+w-144,y+6,18,mx,my,">","下一个镜头",false,() -> select(1));
        String time = seconds(player.time()) + " / " + seconds(shot == null ? 0 : shot.duration()) + " s";
        draw(g,time,x+w-10-font.width(time),y+11,active ? CYAN : TEXT);
        g.fill(left,top-10,left+length,top+9,0xff121f2b);
        for (int i=0;i<=40;i++) {
            int px = left+(length-1)*i/40;
            g.fill(px,top-10,px+1,top-(i%5==0 ? 4 : 7),0xff476073);
        }
        g.fill(left,top,left+length,top+1,0xff506071);
        if (shot != null) {
            for (int k=0;k<shot.keyCount();k++) {
                int px = left+(int)((length-1)*shot.keyTime(k)/shot.duration());
                g.fill(px-2,top-1,px+3,top+2,0xffe4b16d);
                g.fill(px-1,top-2,px+2,top+3,0xffe4b16d);
            }
            int head = left+(int)((length-1)*player.time()/shot.duration());
            g.fill(left,top,head,top+1,CYAN);
            g.fill(head,top-12,head+1,top+10,CYAN);
            g.fill(head-2,top-12,head+3,top-9,CYAN);
            if (mx>=left && mx<left+length && Math.abs(my-top)<12)
                hover = "定位到 " + seconds(shot.duration()*(mx-left)/(length-1)) + " s";
        }

        int bw = (length-21)/8;
        int z = y+63;
        button(g,left,z,bw,mx,my,active && !player.paused() ? "暂停" : "播放","空格  播放 / 暂停",active,this::toggle);
        button(g,left+(bw+3),z,bw,mx,my,"停止","停止并恢复视角",false,Studio::stop);
        button(g,left+2*(bw+3),z,bw,mx,my,"循环","循环当前镜头",player.looping(),() -> player.loop(!player.looping()));
        button(g,left+3*(bw+3),z,bw,mx,my,"机位","记录玩家机位，每次增加 2 秒",false,() -> Studio.attempt(() -> Studio.mark(-1)));
        button(g,left+4*(bw+3),z,bw,mx,my,"撤销","移除上一机位",false,Studio::undo);
        button(g,left+5*(bw+3),z,bw,mx,my,"保存","保存草稿为本地 JSON",Studio.marks() >= 2,() -> Studio.attempt(() -> {
            Studio.stop();
            selected = Studio.saveTake();
        }));
        button(g,left+6*(bw+3),z,bw,mx,my,"重读","重读 JSON · Shift 单击切换 JSON 监听",Studio.watchingData(),
                () -> Studio.attempt(() -> {
                    if (!hasShiftDown()) Studio.refresh(false);
                    else if (Studio.watchingData()) Studio.stopWatching();
                    else Studio.watch(Source.JSON);
                }));
        button(g,left+7*(bw+3),z,length-7*(bw+3),mx,my,"剪辑","打开多轨剪辑台",false,ProjectCommands::panel);
        String status = "锚点 " + Studio.anchorName() + "   /   草稿 " + Studio.marks()
                + "   /   v" + player.revision() + "  " + Studio.watchStatus();
        String hint = Studio.marks() >= 2 ? "/director save <id>" : "Esc 收起   F9 停止";
        String caption = Studio.notice().isEmpty() ? (hover == null ? status : hover) : Studio.notice();
        draw(g,font.plainSubstrByWidth(caption, length-font.width(hint)-5),left,y+91,FAINT);
        draw(g,hint,left+length-font.width(hint),y+91,FAINT);
    }

    private void seek(double x) {
        var shot = player.active();
        if (shot != null) player.seek((x-left)/(length-1)*shot.duration(),System.nanoTime());
    }

    @Override public boolean mouseClicked(double x, double y, int button) {
        if (button != 0) return false;
        for (var b : buttons) if (b.inside(x,y)) { b.action.run(); return true; }
        if (x>=left-2 && x<=left+length+2 && Math.abs(y-top)<=12 && player.find(selected)!=null) {
            wasPlaying = player.active()!=null && !player.paused();
            if (player.active()==null) Studio.start(selected,null);
            player.pause(true,System.nanoTime());
            scrub = true;
            seek(x);
            return true;
        }
        return false;
    }

    @Override public boolean mouseDragged(double x,double y,int button,double dx,double dy) {
        if (!scrub) return false;
        seek(x);
        return true;
    }

    @Override public boolean mouseReleased(double x, double y, int button) {
        if (!scrub) return false;
        scrub = false;
        if (wasPlaying && player.active()!=null) player.pause(false,System.nanoTime());
        return true;
    }

    @Override public boolean keyPressed(int key, int scan, int modifiers) {
        if (key == GLFW.GLFW_KEY_SPACE) { toggle(); return true; }
        if (DirectorMod.Keys.STOP.matches(key,scan)) { Studio.stop(); return true; }
        if (DirectorMod.Keys.PANEL.matches(key,scan)) { onClose(); return true; }
        if (key==GLFW.GLFW_KEY_LEFT || key==GLFW.GLFW_KEY_RIGHT) {
            if (player.active()!=null) {
                player.pause(true,System.nanoTime());
                player.seek(player.time()+(key==GLFW.GLFW_KEY_LEFT ? -1 : 1)/20.0,System.nanoTime());
            }
            return true;
        }
        return super.keyPressed(key,scan,modifiers);
    }
}
