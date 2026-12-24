package director.overlay;

import com.mojang.math.Axis;
import director.timeline.Overlay.*;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import java.util.ArrayList;
import java.util.List;

final class Annotations {
    private Annotations() {}

    static void paint(GuiGraphics g, Font font, Frame frame) {
        for (Mark mark : frame.layer().draw()) {
            double progress = mark.progress(frame.age());
            if (progress<=0 || (mark.color()>>>24)==0) continue;
            Point a = mark.points().get(0);
            if (mark.type()==Kind.TEXT) {
                String visible = mark.visibleText(frame.age());
                float k = (float)mark.size()/font.lineHeight;
                g.pose().pushPose();
                g.pose().translate(a.x(),a.y(),0);
                g.pose().scale(k,k,1);
                String[] lines = visible.split("\n",-1);
                String[] full = mark.text().split("\n",-1);
                for (int i=0;i<lines.length;i++) {
                    // Reserve the final line width so centered typewriter labels don't wobble.
                    int x = switch (mark.align()) {
                        case LEFT -> 0;
                        case CENTER -> -font.width(full[i])/2;
                        case RIGHT -> -font.width(full[i]);
                    };
                    g.drawString(font,lines[i],x,i*font.lineHeight,mark.color(),mark.shadow());
                }
                g.pose().popPose();
            } else if (mark.type()==Kind.CIRCLE) {
                var points = new ArrayList<Point>();
                int steps = Math.max(24,Math.min(192,(int)Math.ceil(mark.size()*2)));
                for (int i=0;i<=steps;i++) {
                    double angle = 2*Math.PI*i/steps;
                    points.add(new Point(a.x()+mark.size()*Math.sin(angle),a.y()-mark.size()*Math.cos(angle)));
                }
                path(g,points,mark,progress);
            } else if (mark.type()==Kind.RECT) {
                Point b = mark.points().get(1);
                if (mark.fill()) {
                    double w = (b.x()-a.x())*progress, h = b.y()-a.y();
                    box(g,a.x()+Math.min(0,w),a.y()+Math.min(0,h),Math.abs(w),Math.abs(h),0,mark.color(),0);
                } else path(g,List.of(a,new Point(b.x(),a.y()),b,new Point(a.x(),b.y()),a),mark,progress);
            } else path(g,mark.points(),mark,progress);
            // GuiGraphics batches text and solid shapes separately. Preserve the author's order.
            g.flush();
        }
    }

    private static void path(GuiGraphics g,List<Point> points,Mark mark,double progress) {
        double length = 0;
        for (int i=1;i<points.size();i++) length += distance(points.get(i-1),points.get(i));
        double remaining = length*progress;
        for (int i=1; i<points.size() && remaining>0; i++) {
            Point a = points.get(i-1), b = points.get(i);
            double segment = distance(a,b);
            if (segment==0) continue;
            double drawn = Math.min(remaining,segment);
            double angle = Math.atan2(b.y()-a.y(),b.x()-a.x());
            line(g,a,drawn,angle,mark);
            if (mark.type()==Kind.ARROW) {
                Point tip = new Point(a.x()+drawn*Math.cos(angle),a.y()+drawn*Math.sin(angle));
                double head = Math.min(drawn*.45,Math.max(5,mark.stroke()*4));
                line(g,tip,head,angle+Math.PI-.5,mark);
                line(g,tip,head,angle+Math.PI+.5,mark);
            }
            remaining -= segment;
        }
    }

    private static double distance(Point a,Point b) {
        return Math.hypot(b.x()-a.x(),b.y()-a.y());
    }

    private static void line(GuiGraphics g, Point a, double width, double angle, Mark mark) {
        box(g,a.x(),a.y(),width,mark.stroke(),angle,mark.color(),-.5);
    }

    private static void box(GuiGraphics g,double x,double y,double w,double h,double angle,int color,double offset) {
        if (w<=0 || h<=0) return;
        g.pose().pushPose();
        g.pose().translate(x,y,0);
        g.pose().mulPose(Axis.ZP.rotation((float)angle));
        g.pose().scale((float)w,(float)h,1);
        if (offset!=0) g.pose().translate(0,offset,0);
        g.fill(0,0,1,1,color);
        g.pose().popPose();
    }
}
