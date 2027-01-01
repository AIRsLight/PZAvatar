package bridge;

import java.io.IOException;
import java.util.*;
import static bridge.FxGraph.*;
import static bridge.MotionSet.require;

/** Resolve NDMF's final parameter names once, keeping the original network layout intact. */
final class MotionLink {
    private static <T> T[] join(T[] a,T[] b){
        var out=Arrays.copyOf(a,a.length+b.length);
        System.arraycopy(b,0,out,a.length,b.length);
        return out;
    }
    private static int index(int i,int[] table)throws IOException{
        if(i==-1)return -1;
        require(i>=0 && i<table.length);
        return table[i];
    }
    private static int relocate(int i,int total,int base)throws IOException{
        require(i>=0 && i<total);
        return base+i;
    }
    private static void routes(Route[] routes,int[] params)throws IOException{
        for(var route:routes)for(var c:route.conditions)c.param=index(c.param,params);
    }
    static FxGraph connect(Pack p,MotionSet set,MotionSet.Program source)throws IOException{
        var old=p.fx;
        require(old!=null && source.samples.length==source.clips.length && source.origins.length==source.layers.length);
        require(source.emotes.length==set.emote.length);
        for(int i=0;i<source.emotes.length;i++){
            int id=source.emotes[i];
            require(id>=0 && id<=set.samples.size());
            set.emote[i]=id;
        }
        var g=new FxGraph();
        g.meshes=old.meshes;g.faces=old.faces;g.shapes=old.shapes;g.active=old.active;g.height=old.height;
        g.transforms=old.transforms;g.links=old.links;g.morphs=old.morphs;g.pages=old.pages;
        var names=new HashMap<>(old.byName);
        var params=new ArrayList<>(Arrays.asList(old.parameters));
        int[] map=new int[source.parameters.length];
        for(int i=0;i<map.length;i++){
            var q=source.parameters[i];
            require(!q.expression && !q.network && !q.saved);
            var known=names.get(q.name);
            if(known==null){
                known=params.size();names.put(q.name,known);params.add(q);
            }else if(!params.get(known).expression){
                var prior=params.get(known);
                var copy=new Parameter();copy.name=q.name;
                copy.type=q.type;copy.initial=prior.initial!=0?prior.initial:q.initial;
                params.set(known,copy);
            }
            map[i]=known;
        }
        g.parameters=params.toArray(Parameter[]::new);
        for(var c:source.channels){
            require("parameter".equals(c.kind));
            c.target=index(c.target,map);
        }
        int base=old.clips.length;
        for(int i=0;i<source.clips.length;i++){
            var c=source.clips[i];
            c.x=index(c.x,map);c.y=index(c.y,map);
            c.body=source.samples[i];
            require(c.body>=0 && c.body<=set.samples.size());
            for(var curve:c.curves)
                curve.channel=relocate(curve.channel,source.channels.length,old.channels.length);
            for(var child:c.children){
                child.clip=relocate(child.clip,source.clips.length,base);
                child.param=index(child.param,map);
            }
        }
        for(int i=0;i<source.layers.length;i++){
            Layer l=source.layers[i];
            l.origin=source.origins[i];require(l.origin>=1 && l.origin<=5);
            routes(l.any,map);
            for(var e:l.entries)routes(e.routes,map);
            for(var s:l.states){
                routes(s.next,map);
                if(s.clip!=-1)s.clip=relocate(s.clip,source.clips.length,base);
                s.time=index(s.time,map);s.speedParam=index(s.speedParam,map);
                for(var d:s.drivers){
                    require(d.kind!=null);
                    d.param=index(d.param,map);d.source=index(d.source,map);
                }
                if(l.origin==3)s.drivers=new Driver[0]; // Already run by the original FX layer.
            }
            if(l.origin==2){
                int entry=l.states[l.entries[0].start].clip;
                if(entry>=base){
                    var root=source.clips[entry-base];
                    if(root.x>=0 && root.y>=0 &&
                       (params.get(root.x).name.equals("VelocityX") || params.get(root.y).name.equals("VelocityZ")))
                        l.origin=1;
                }
            }
        }
        g.channels=join(old.channels,source.channels);
        g.clips=join(old.clips,source.clips);
        g.layers=join(old.layers,source.layers);
        g.validate(p);
        require(g.schema.equals(old.schema));
        return g;
    }
}
