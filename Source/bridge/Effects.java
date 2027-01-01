package bridge;

import java.util.*;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import static bridge.EffectData.*;
import static bridge.Builtins.clamp;

final class Effects {
    static final int CAP=384,MAX_LIGHTS=6;
    final Avatars.Actor actor;
    final EffectAudio.Voice[] voices;
    final float[] lamp=new float[4*MAX_LIGHTS],color=new float[4*MAX_LIGHTS],axis=new float[4*MAX_LIGHTS];
    int count,lights;
    volatile long drawn;
    volatile SceneLights.Preview preview;
    private Rig previous;
    private double ox,oy,oz;
    private final Random random=new Random();
    private final Matrix4f model=new Matrix4f(),inverse=new Matrix4f(),attachment=new Matrix4f();
    private final Vector3f origin=new Vector3f(),fwd=new Vector3f(),up=new Vector3f(),right=new Vector3f(),tmp=new Vector3f();
    private final Vector3f shift=new Vector3f(),gravity=new Vector3f();
    private static final class Source {
        final Vector3f last=new Vector3f();
        int live;
        float age,debt;
        boolean emitting,on;
    }
    static final class Particle {
        int source;
        final Vector3f p=new Vector3f(),speed=new Vector3f(),point=new Vector3f();
        float size,life,age,r,g,b,a,fall;
        final float[] rgba=new float[4];
        float width,z;
        boolean bounce,started;
    }
    final Particle[] sprites;
    private final int[] queue=new int[96];
    private final Vector3f[] points=new Vector3f[96];
    private int events;
    private final Source[] sources;
    Effects(Avatars.Actor a){
        actor=a;
        var defs=a.asset.pack.effects.emitters;
        sources=new Source[defs.length];
        voices=new EffectAudio.Voice[a.asset.pack.effects.sounds.length==0?0:defs.length];
        int max=0;
        for(int i=0;i<defs.length;i++){
            if(defs[i].kind==PARTICLE){sources[i]=new Source();max+=defs[i].limit;}
            if(defs[i].kind==SOUND && voices.length>0)voices[i]=new EffectAudio.Voice();
        }
        sprites=new Particle[Math.min(CAP,max)];
    }
    void reset(){
        for(Source s:sources)if(s!=null){s.live=0;s.on=s.emitting=false;s.age=s.debt=0;}
        count=lights=0;drawn=0;previous=null;preview=null;
    }
    private float noise(){return random.nextFloat()*2-1;}
    private void basis(Emitter e){
        fwd.set(e.forward[0],e.forward[1],e.forward[2]).normalize();
        up.set(e.up[0],e.up[1],e.up[2]).normalize();
        up.cross(fwd,right).normalize();
        if(!right.isFinite() || !fwd.isFinite()){right.set(1,0,0);up.set(0,1,0);fwd.set(0,0,1);}
    }
    private void spawn(Rig rig,int id,Emitter e,Animation fx,Source src,int n){
        n=Math.min(n,Math.min(e.limit-src.live,sprites.length-count));
        if(n<=0)return;
        basis(e);
        Vector3f rest=rig.pack.nodes[e.node].rest();
        model.mul(rig.pose[e.node],attachment);
        for(int j=0;j<n;j++){
            Particle q=sprites[count];
            if(q==null)sprites[count]=q=new Particle();
            count++;src.live++;
            q.source=id;q.age=0;q.width=0;q.started=false;
            q.p.set(rest);q.speed.set(fwd);
            if(e.shape==3){
                q.p.fma(noise()*e.extent[0]*e.unit*.5f,right).fma(noise()*e.extent[1]*e.unit*.5f,up)
                    .fma(noise()*e.extent[2]*e.unit*.5f,fwd);
            }else if(e.shape>0){
                double angle=random.nextDouble()*Math.PI*2;
                float radius=(float)Math.sqrt(random.nextFloat());
                tmp.set(right).mul((float)Math.cos(angle)).fma((float)Math.sin(angle),up);
                if(e.shape==1){
                    float z=noise();
                    tmp.mul((float)Math.sqrt(1-z*z)).fma(z,fwd);
                    q.speed.set(tmp);
                }else if(e.shape==4)q.speed.set(tmp);
                else{
                    double a=Math.toRadians(e.angle*radius);
                    q.speed.mul((float)Math.cos(a)).fma((float)Math.sin(a),tmp);
                }
                q.p.fma(e.radius*radius*e.unit,tmp);
            }
            q.life=clamp(e.value(fx,5)+noise()*e.spread[0],.016f,10);
            q.speed.mul(e.unit*clamp(e.value(fx,6)+noise()*e.spread[1],-24,24));
            q.size=e.unit*clamp(e.value(fx,7)+noise()*e.spread[2],0,4);
            q.fall=-9.81f*e.unit*clamp(e.value(fx,9),-3,3);
            q.bounce=e.value(fx,13)>.5f;
            q.r=e.value(fx,0)*e.tint[0];q.g=e.value(fx,1)*e.tint[1];
            q.b=e.value(fx,2)*e.tint[2];q.a=e.value(fx,3)*e.tint[3];
            if(e.world){attachment.transformPosition(q.p);attachment.transformDirection(q.speed);}
        }
    }

    private void updateEmitter(Rig rig,Emitter e,int id,Animation fx,float dt,boolean permitted){
        Source src=sources[id];
        if(!permitted || !e.active(fx) || (!e.play && !e.child)){
            src.age=src.debt=0;src.on=src.emitting=false;return;
        }
        rig.pose[e.node].transformPosition(rig.pack.nodes[e.node].rest(),origin);
        model.transformPosition(origin);
        if(!origin.isFinite()){src.on=false;return;}
        boolean fresh=!src.on;
        if(fresh){src.age=-e.delay;src.last.set(origin);src.debt=0;}
        src.on=true;
        if(e.child)return;
        float dist=src.last.add(shift).distance(origin);
        src.last.set(origin);
        float before=src.age;
        src.age+=dt;
        boolean emit=e.value(fx,8)>.5f && (e.loop || before<e.duration) && src.age>=0;
        if(emit){
            float a=Math.max(0,before),b=e.loop?src.age:Math.min(e.duration,src.age);
            src.debt+=clamp(e.value(fx,4),0,120)*Math.max(0,b-a)
                +(fresh?0:clamp(e.value(fx,11),0,64)*Math.min(dist,1));
            int n=(int)src.debt;
            src.debt-=n;
            for(int k=0;k<e.burst.length;k+=2){
                float t=e.burst[k];
                if(e.loop && t<=a)t+=Math.max(0,(float)Math.floor((a-t)/e.duration)+1)*e.duration;
                if(t>a && t<=b || !src.emitting && e.burst[k]==0)
                    n+=Math.round(clamp(k==0?e.value(fx,12):e.burst[k+1],0,256));
            }
            spawn(rig,id,e,fx,src,n);
        }
        src.emitting=emit;
    }
    private void event(Rig rig,Particle q,Emitter e,int type){
        for(int k=0;k<e.links.length && events<queue.length;k+=3){
            if(e.links[k+1]!=type || random.nextFloat()>=e.links[k+2])continue;
            queue[events]=(int)e.links[k];
            if(points[events]==null)points[events]=new Vector3f();
            if(e.world)points[events].set(q.p);
            else model.transformPosition(rig.pose[e.node].transformPosition(q.p,points[events]));
            events++;
        }
    }
    private void children(Rig rig,Emitter[] items,Animation fx){
        for(int i=0;i<events && count<sprites.length;i++){
            int id=queue[i];
            Emitter e=items[id];
            Source s=sources[id];
            if(!s.on || e.value(fx,8)<.5f || !points[i].isFinite())continue;
            int n=e.burst.length>0?Math.round(clamp(e.value(fx,12),0,64)):
                Math.round(clamp(e.value(fx,4)*Math.min(e.duration,.1f),0,16));
            if(n<=0)continue;
            int start=count;
            spawn(rig,id,e,fx,s,n);
            if(start==count)continue;
            var rest=rig.pack.nodes[e.node].rest();
            if(e.world)points[i].sub(attachment.transformPosition(rest,tmp));
            else{
                if(Math.abs(attachment.determinant3x3())<1e-6f)continue;
                attachment.invert().transformPosition(points[i]).sub(rest);
            }
            for(int j=start;j<count;j++)sprites[j].p.add(points[i]);
        }
    }
    private void light(Rig rig,Emitter e,Animation fx,Matrix4f world){
        float energy=clamp(e.value(fx,4),0,4);
        float range=clamp(e.value(fx,5)*e.unit,0,6);
        if(energy<=0 || range<.001f || lights>=MAX_LIGHTS)return;
        world.mul(rig.pose[e.node],attachment);
        attachment.transformPosition(rig.pack.nodes[e.node].rest(),origin);
        fwd.set(e.forward[0],e.forward[1],e.forward[2]);
        attachment.transformDirection(fwd).normalize();
        if(!origin.isFinite() || !fwd.isFinite())return;
        float scale=world.transformDirection(tmp.set(1,0,0)).length();
        if(!Float.isFinite(scale) || scale<=0)return;
        int p=4*lights++;
        lamp[p]=origin.x;lamp[p+1]=origin.y;lamp[p+2]=origin.z;lamp[p+3]=range*scale;
        for(int j=0;j<3;j++)color[p+j]=clamp(energy*e.value(fx,j),0,4);
        float outer=clamp(e.value(fx,6),1,175);
        axis[p]=fwd.x;axis[p+1]=fwd.y;axis[p+2]=fwd.z;
        axis[p+3]=e.spot?(float)Math.cos(Math.toRadians(outer*.5)):-2;
        color[p+3]=e.spot?(float)Math.cos(Math.toRadians(clamp(e.value(fx,7),0,outer-.1f)*.5)):-1;
        if(preview==null){
            model.mul(rig.pose[e.node],attachment);
            attachment.transformPosition(rig.pack.nodes[e.node].rest(),origin);
            origin.sub(model.m30(),model.m31(),model.m32());
            if(e.spot){
                attachment.transformDirection(fwd.set(e.forward[0],e.forward[1],e.forward[2])).normalize();
                origin.fma(Math.min(1.5f,range*.7f),fwd);
            }
            preview=SceneLights.project(-origin.x,-origin.z,range*1.5f,color[p],color[p+1],color[p+2]);
        }
    }
    void update(Rig rig,Matrix4f placement,Matrix4f world,double x,double y,double z,long now){
        rig.effects=this;
        var emitters=rig.pack.effects.emitters;
        if(emitters.length==0)return;
        if(previous!=rig || now-drawn>500000000L || now<drawn || Math.abs(ox-x)+Math.abs(oy-y)+Math.abs(oz-z)>6)reset();
        float dt=drawn==0?0:Math.min(.1f,(now-drawn)*1e-9f);
        shift.set((float)(ox-x),(float)(oy-y),(float)(oz-z));
        if(previous==null)shift.zero();
        previous=rig;ox=x;oy=y;oz=z;drawn=now;lights=0;preview=null;
        if(!placement.isFinite() || Math.abs(placement.determinant3x3())<1e-6f){reset();return;}
        model.set(placement);model.invert(inverse);
        model.transformDirection(gravity.set(0,1,0));
        boolean particles=actor.allows(Avatars.PARTICLES),lamps=actor.allows(Avatars.LIGHTS);
        Animation fx=actor.fx;
        int existing=count;
        events=0;
        for(int i=0;i<emitters.length;i++){
            var e=emitters[i];
            if(e.kind==LIGHT && lamps && e.active(fx))light(rig,e,fx,world);
            if(e.kind==PARTICLE)updateEmitter(rig,e,i,fx,dt,particles);
        }
        for(int i=count-1;i>=0;i--){
            Particle q=sprites[i];
            var e=emitters[q.source];
            Source s=sources[q.source];
            boolean birth=!q.started;
            q.started=true;
            q.age+=dt;
            if(e.world && i<existing)q.p.add(shift);
            if(!s.on || q.age>=q.life || !q.p.isFinite()){
                if(s.on && q.age>=q.life)event(rig,q,e,2);
                sprites[i]=sprites[--count];sprites[count]=q;s.live--;continue;
            }
            if(birth)event(rig,q,e,0);
            if(e.world){
                q.speed.fma(q.fall*dt,gravity);
            }else q.speed.y+=q.fall*dt;
            q.p.fma(dt,q.speed);
            if(q.bounce && q.p.y<(e.world?model.m31():0) && q.speed.y<0){
                q.p.y=e.world?model.m31():0;q.speed.y*=-.32f;
                if(q.speed.y>.02f)event(rig,q,e,1);
            }
            if(e.hidden){q.width=0;continue;}
            if(e.world)inverse.transformPosition(q.p,q.point);
            else rig.pose[e.node].transformPosition(q.p,q.point);
            float t=8*q.age/q.life;
            int k=Math.min(7,(int)t);
            float f=t-k;
            k*=5;
            for(int j=0;j<4;j++)q.rgba[j]=e.over[k+j]*(1-f)+e.over[k+j+5]*f;
            q.rgba[0]*=q.r;q.rgba[1]*=q.g;q.rgba[2]*=q.b;q.rgba[3]*=q.a;
            q.width=clamp(q.size*(e.over[k+4]*(1-f)+e.over[k+9]*f),0,1.6f);
        }
        if(events>0)children(rig,emitters,fx);
    }
}
