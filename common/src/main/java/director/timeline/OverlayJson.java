package director.timeline;

import com.google.gson.*;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import director.timeline.Overlay.*;
import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Small, closed schema. Reject malformed cues before replacing a running shot. */
final class OverlayJson {
    static final int MAX = 256;
    private final String path;
    private final JsonObject data;

    private OverlayJson(String path, JsonElement value) {
        this.path = path;
        if (!value.isJsonObject()) throw bad("expected an object");
        data = value.getAsJsonObject();
    }

    static void read(JsonReader reader, List<Overlay> layers) throws IOException {
        if (reader.peek()!=JsonToken.BEGIN_ARRAY) throw new IllegalArgumentException(reader.getPath()+" expected array");
        reader.beginArray();
        while (reader.hasNext()) {
            if (layers.size()>=MAX) throw new IllegalArgumentException("每个镜头最多 256 个叠加层");
            layers.add(new OverlayJson(reader.getPath(),value(reader,0)).layer());
        }
        reader.endArray();
    }

    static Overlay parse(String json) {
        if (json==null || json.length()>262144) throw new IllegalArgumentException("无效的 overlay JSON");
        try (var r = new JsonReader(new StringReader(json))) {
            Overlay layer = new OverlayJson("overlay",value(r,0)).layer();
            if (r.peek()!=JsonToken.END_DOCUMENT) throw new IllegalArgumentException("expected one overlay");
            return layer;
        } catch (IOException ex) {
            throw new IllegalArgumentException("Invalid overlay JSON: "+ex.getMessage(),ex);
        }
    }

    // Keep the same strict reader as ShotJson, including duplicate-key checks.
    private static JsonElement value(JsonReader r,int depth) throws IOException {
        if (depth>8) throw new IllegalArgumentException(r.getPath()+" too deeply nested");
        switch (r.peek()) {
            case BEGIN_OBJECT -> {
                var obj = new JsonObject();
                r.beginObject();
                while (r.hasNext()) {
                    String key = r.nextName();
                    if (obj.has(key)) throw new IllegalArgumentException(r.getPath()+" duplicate field");
                    obj.add(key,value(r,depth+1));
                }
                r.endObject();
                return obj;
            }
            case BEGIN_ARRAY -> {
                var values = new JsonArray();
                r.beginArray();
                while (r.hasNext()) {
                    if (values.size()>=512) throw new IllegalArgumentException(r.getPath()+" array too long");
                    values.add(value(r,depth+1));
                }
                r.endArray();
                return values;
            }
            case NUMBER -> { return new JsonPrimitive(r.nextDouble()); }
            case BOOLEAN -> { return new JsonPrimitive(r.nextBoolean()); }
            case STRING -> { return new JsonPrimitive(r.nextString()); }
            default -> throw new IllegalArgumentException(r.getPath()+" unsupported value");
        }
    }

    private Overlay layer() {
        Space space = option("space", Space.SCREEN);
        boolean screen = space==Space.SCREEN;
        Vector at = vector("at",screen ? new Vector(960,540,0) : null,screen ? 2 : 3);
        boolean billboard = !screen && flag("billboard",false);
        double perspective = screen ? number("perspective",1600,10,100000) : 0;
        double start = number("start",0,0,86400);
        double duration = number("duration",Double.POSITIVE_INFINITY,.001,86400);
        double fadeIn = number("fadeIn",0,0,86400);
        double fadeOut = number("fadeOut",0,0,86400);
        if ((fadeOut>0 && !Double.isFinite(duration)) || fadeIn+fadeOut>duration+1e-9)
            throw bad("fadeOut needs duration, fades must fit duration");
        Vector canvas = vector("canvas",new Vector(480,270,0),2);
        int w = integer("canvas width",canvas.x(),16,1024);
        int h = integer("canvas height",canvas.y(),16,1024);
        int resolution = integer("resolution",number("resolution",0,1,4),0,4);
        if (Math.max(w,h)*resolution>4096 || (long)w*h*resolution*resolution>8388608)
            throw bad("canvas exceeds 8 megapixels");
        double span = number("width",screen ? w*4 : 4,.001,100000);
        String gui = string("gui",null);
        if (gui!=null && !gui.matches("(grab:)?[a-z0-9_-]{1,64}")) throw bad("invalid gui id");
        Vector zero = new Vector(0,0,0);
        Pose initial = new Pose(0,zero,vector("rotation",zero,3),number("scale",1,.001,1000),
                number("opacity",1,0,1),option("ease",Ease.SMOOTH));
        List<Pose> poses = new ArrayList<>();
        poses.add(initial);
        JsonArray motion = array("motion",0,128);
        for (int i=0;i<motion.size();i++) {
            var key = new OverlayJson(path+".motion["+i+"]",motion.get(i));
            Pose prev = poses.get(poses.size()-1);
            double t = key.number("t",null,0,86400);
            if (i==0 && t==0) poses.clear();
            else if (t<=prev.t()) throw key.bad("motion times must increase");
            poses.add(new Pose(t,key.vector("offset",prev.offset(),screen ? 2 : 3),
                    key.vector("rotation",prev.rotation(),3),key.number("scale",prev.scale(),.001,1000),
                    key.number("opacity",prev.opacity(),0,1),key.option("ease",prev.ease())));
            key.finish();
        }
        var marks = new ArrayList<Mark>();
        JsonArray draw = array("draw",0,128);
        for (int i=0;i<draw.size();i++)
            marks.add(new OverlayJson(path+".draw["+i+"]",draw.get(i)).mark());
        if (marks.isEmpty() && gui==null) throw bad("provide gui or draw");
        finish();
        return new Overlay(start,duration,fadeIn,fadeOut,space,at,billboard,perspective,
                w,h,resolution,span,gui,poses,marks);
    }

    private Mark mark() {
        Kind type = option("type",Kind.class,null);
        String color = string("color","#ffffff");
        if (!color.matches("#(?:[a-fA-F0-9]{6}|[a-fA-F0-9]{8})")) throw bad("expected #RRGGBB or #AARRGGBB");
        int argb = (int)Long.parseLong(color.substring(1),16);
        if (color.length()==7) argb |= 0xff000000;
        boolean text = type==Kind.TEXT, circle = type==Kind.CIRCLE;
        List<Point> points = new ArrayList<>();
        if (type==Kind.PATH) {
            var array = array("points",2,256);
            for (var element : array) points.add(point(coords("points",element,2)));
        } else if (text || circle) {
            points.add(point(vector("at",null,2)));
        } else {
            points.add(point(vector("from",null,2)));
            points.add(point(vector("to",null,2)));
        }
        String label = text ? string("text","") : "";
        if (text && (label.isEmpty() || label.length()>2048)) throw bad("text needs 1–2048 characters");
        double size = text ? number("size",12,1,512) : circle ? number("radius",null,.1,4096) : 0;
        var mark = new Mark(type,points,size,text ? 0 : number("stroke",1,.1,256),argb,label,
                text ? option("align",Align.LEFT) : Align.LEFT, text && flag("shadow",false),
                type==Kind.RECT && flag("fill",false),number("delay",0,0,86400),number("reveal",0,0,86400));
        finish();
        return mark;
    }

    private Point point(Vector v) { return new Point(v.x(),v.y()); }

    private JsonArray array(String name,int min,int max) {
        JsonElement e = data.remove(name);
        if (e==null && min==0) return new JsonArray();
        if (e==null || !e.isJsonArray() || e.getAsJsonArray().size()<min || e.getAsJsonArray().size()>max)
            throw bad(name+" needs "+min+"–"+max+" entries");
        return e.getAsJsonArray();
    }
    private Vector vector(String name,Vector fallback,int length) {
        JsonElement e = data.remove(name);
        if (e==null && fallback!=null) return fallback;
        return coords(name,e,length);
    }
    private Vector coords(String name,JsonElement e,int length) {
        if (e==null || !e.isJsonArray() || e.getAsJsonArray().size()!=length)
            throw bad(name+" needs "+length+" coordinates");
        double[] v = new double[3];
        for (int i=0;i<length;i++) v[i]=bounded(name,e.getAsJsonArray().get(i),-30000000,30000000);
        return new Vector(v[0],v[1],v[2]);
    }
    private int integer(String name,double value,int min,int max) {
        if (value!=(int)value || value<min || value>max) throw bad(name+" needs an integer "+min+"–"+max);
        return (int)value;
    }
    private double number(String name,Number fallback,double min,double max) {
        JsonElement e = data.remove(name);
        if (e==null && fallback!=null) return fallback.doubleValue();
        return bounded(name,e,min,max);
    }
    private double bounded(String name,JsonElement e,double min,double max) {
        if (e instanceof JsonPrimitive p && p.isNumber() && p.getAsDouble()>=min && p.getAsDouble()<=max)
            return p.getAsDouble();
        throw bad(name+" expected number "+min+"–"+max);
    }
    private boolean flag(String name,boolean fallback) {
        JsonElement e = data.remove(name);
        if (e==null) return fallback;
        if (e instanceof JsonPrimitive p && p.isBoolean()) return p.getAsBoolean();
        throw bad(name+" expected boolean");
    }
    private String string(String name,String fallback) {
        JsonElement e = data.remove(name);
        if (e==null) return fallback;
        if (e instanceof JsonPrimitive p && p.isString()) return p.getAsString();
        throw bad(name+" expected string");
    }
    private <E extends Enum<E>> E option(String name,E fallback) {
        return option(name,fallback.getDeclaringClass(),fallback);
    }
    private <E extends Enum<E>> E option(String name,Class<E> klass,E fallback) {
        String value = string(name,null);
        if (value==null && fallback!=null) return fallback;
        if (value!=null) {
            try { return Enum.valueOf(klass,value.toUpperCase(Locale.ROOT)); }
            catch (IllegalArgumentException ignored) {}
        }
        throw bad("invalid "+name);
    }
    private void finish() {
        if (data.size()!=0) throw bad("unknown field "+data.keySet().iterator().next());
    }
    private IllegalArgumentException bad(String detail) { return new IllegalArgumentException(path+": "+detail); }
}
