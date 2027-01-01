package bridge;

import se.krka.kahlua.integration.annotations.LuaMethod;
import bridge.Avatars.Actor;

public final class Controls {
    private Controls(){}
    @LuaMethod(name="PZARegisterAvatar",global=true)
    public static boolean registerAvatar(String modId,String relativePath,String label){
        return Avatars.register(modId,relativePath,label);
    }
    @LuaMethod(name="PZA5Icon",global=true)
    public static zombie.core.textures.Texture icon(int id){
        Actor actor=Avatars.self;
        return actor==null?null:actor.asset.icon(id);
    }
    @LuaMethod(name="PZA4Get",global=true)
    public static String get(String field,int x,int y){
        if(field==null)return "";
        switch(field){
            case "count":return Integer.toString(Avatars.count());
            case "selected":return Integer.toString(Avatars.selected());
            case "label":return Avatars.label(x);
            case "source":return Avatars.source(x);
            case "message":return Avatars.message;
            case "loading":return Avatars.loading();
            case "broadcast":return Avatars.broadcast?"1":"0";
            case "safety":return Avatars.allowed(x)?"1":"0";
        }
        Actor a=Avatars.self;
        if(a==null)return field.equals("state")?"none:-:-":"";
        synchronized(a){
            Animation fx=a.fx;
            switch(field){
                case "name":return a.asset.pack.name;
                case "key":return a.asset.key;
                case "bits":return Integer.toString(Sync.bits(a));
                case "base":return a.motion.enabled?"1":"0";
                case "motionNet":return Sync.room(a) && Avatars.broadcast?"1":"0";
                case "motions":return Integer.toString(a.motion.count());
                case "motion":return Integer.toString(a.motion.action);
                case "emote":return a.motion.set!=null && x>0 && x<17 && a.motion.set.emote[x]>0?"1":"0";
                case "emoteParam":return Integer.toString(fx==null?-1:fx.graph.byName.getOrDefault("VRCEmote",-1));
                case "state":
                    if(!Avatars.broadcast)return "none:-:-";
                    if(Sync.bits(a)>Sync.MAX_BITS)return "";
                    return Sync.state(a);
            }
            if(fx==null)return "";
            FxGraph g=fx.graph;
            if("quick".equals(field) && x>=0 && x<2)return Integer.toString(a.quick[x]);
            if(field.equals("parameters"))return Integer.toString(g.parameters.length);
            if(x>=0 && x<g.parameters.length){
                var q=g.parameters[x];
                switch(field){
                    case "paramName":return q.name;
                    case "paramType":return Integer.toString(q.type);
                    case "paramValue":return Float.toString(fx.read(x));
                    case "network":return q.network?"1":"0";
                    case "shared":return Avatars.broadcast && (q.network ||
                        q.name.equals("VRCEmote") && Sync.emoteRoom(a,x))?"1":"0";
                    case "saved":return q.saved?"1":"0";
                    case "writable":return writable(g,x)?"1":"0";
                    case "useful":return fx.useful.get(x) && writable(g,x)?"1":"0";
                }
            }
            if(x<0 || x>=g.pages.length)return "";
            var items=g.pages[x].items;
            if(field.equals("size"))return Integer.toString(items.length);
            if(y<0 || y>=items.length)return "";
            var c=items[y];
            return switch(field){
                case "title" -> c.name;
                case "icon" -> Integer.toString(c.icon);
                case "kind" -> c.kind;
                case "page" -> Integer.toString(c.page);
                case "value" -> Float.toString(c.value);
                case "target" -> Integer.toString(c.param);
                case "axis1","axis2","axis3","axis4" -> {
                    int i=field.charAt(4)-'1';
                    yield Integer.toString(i<c.axes.length?c.axes[i]:-1);
                }
                default -> "";
            };
        }
    }
    private static boolean writable(FxGraph g,int i){
        return i>=0 && i<g.parameters.length && (g.parameters[i].expression || g.parameters[i].name.equals("VRCEmote"))
            && !Builtins.is(g.parameters[i].name);
    }
    @LuaMethod(name="PZA4Do",global=true)
    public static boolean command(String action,int i,double v){
        if(action==null || !Double.isFinite(v))return false;
        long now=System.nanoTime();
        switch(action){
            case "session":return ViewpointSupport.session(v==1);
            case "select":return Avatars.select(i);
            case "refresh":Avatars.refresh();return true;
            case "broadcast":return Avatars.broadcast(v==1);
            case "safety":return (v==0 || v==1) && Avatars.allow(i,v==1);
            case "flush":Avatars.tick(now,true);return true;
            case "tick":Avatars.tick(now,false);return true;
            case "reset":Avatars.reset();return true;
        }
        Actor a=Avatars.self;
        if(a==null || a.fx==null)return false;
        synchronized(a){
            var fx=a.fx;
            if("base".equals(action) && a.motion.set!=null && (v==0 || v==1)){
                a.motion.enabled=v==1;a.motion.resolve(fx,now);
                fx.dirty++;Avatars.save(a);return true;
            }
            if("clear".equals(action)){
                a.quick[0]=a.quick[1]=-1;fx.dirty++;Avatars.save(a);return true;
            }
            if("quick".equals(action)){
                if(i<0 || i>=2 || !writable(fx.graph,a.quick[i]))return false;
                float target=a.quickValue[i];
                if(!a.quickPulse[i] && Math.abs(fx.read(a.quick[i])-target)<.0001f)target=0;
                int ms=fx.graph.parameters[a.quick[i]].name.equals("VRCEmote")?a.motion.pulse((int)target):250;
                fx.pulse(a.quick[i],target,a.quickPulse[i]?ms:0,now);
                fx.evaluate(0);return true;
            }
            if(!writable(fx.graph,i) || v< -1 || v>255)return false;
            if("pin0".equals(action)||"pin1".equals(action)||"pulse0".equals(action)||"pulse1".equals(action)){
                int slot=action.endsWith("0")?0:1;
                a.quick[slot]=a.quick[slot]==i && a.quickValue[slot]==(float)v?-1:i;
                a.quickValue[slot]=(float)v;a.quickPulse[slot]=action.startsWith("pulse");
                fx.dirty++;Avatars.save(a);return true;
            }
            if("button".equals(action)){
                int ms=fx.graph.parameters[i].name.equals("VRCEmote")?a.motion.pulse((int)v):250;
                fx.pulse(i,(float)v,ms,now);
            }
            else if("set".equals(action))fx.pulse(i,(float)v,0,now);
            else return false;
            fx.evaluate(0);
            return true;
        }
    }
    @LuaMethod(name="PZA4Remote",global=true)
    public static boolean remote(int id,String owner,String key,String schema,String data){
        return Avatars.receive(id,owner,key,schema,data,System.nanoTime());
    }
}
