package bridge;

import zombie.core.skinnedmodel.model.ModelInstance;
import zombie.core.skinnedmodel.model.ModelSlotRenderData;
import org.joml.Vector3f;

/** Per-pass lighting, in the same coordinates as the normal and the posed position. */
final class Lighting {
    static final int WORLD=1, DEFERRED=2, PORTRAIT=3, SHADOW=4;
    final float[] positions=new float[5*4], colors=new float[5*3];
    final Vector3f direction=new Vector3f(.35f,.76f,-.48f).normalize();
    final Vector3f eye=new Vector3f();
    int mode,count;
    float key=1;

    Lighting local(ModelSlotRenderData slot){
        return local(slot.effectLights,slot.x,slot.y,slot.z,slot.animPlayerAngle,slot.outside);
    }
    Lighting local(ModelInstance.EffectLight[] lights,float x,float y,float z,float angle,boolean outside){
        mode=WORLD;
        count=0;
        float cs=(float)Math.cos(angle),sn=(float)Math.sin(angle);
        direction.set(.38f*cs-.48f*sn,.84f,-.38f*sn-.48f*cs).normalize();
        key=outside?.78f:.34f;
        if(lights==null)return this;
        for(ModelInstance.EffectLight light:lights){
            if(count==5)break;
            if(light==null || light.radius<=0 || !(light.r+light.g+light.b>0))continue;
            float dx=light.x-x,dy=light.y-y,dz=light.z-z;
            if(!Float.isFinite(dx+dy+dz+light.r+light.g+light.b))continue;
            // The base game rotates -yaw, mirrors X and swaps the vertical and depth axes.
            float range=(float)Math.sqrt(dx*dx+dy*dy+dz*dz);
            if(range>=light.radius)continue;
            int p=count*4,c=count*3;
            positions[p]=-(cs*dx+sn*dy);
            positions[p+1]=dz;
            positions[p+2]=cs*dy-sn*dx;
            positions[p+3]=light.radius;
            colors[c]=Math.max(light.r,0);
            colors[c+1]=Math.max(light.g,0);
            colors[c+2]=Math.max(light.b,0);
            count++;
        }
        return this;
    }
    Lighting deferred(Vector3f camera,float x,float y,float z,float amount){
        count=0;
        mode=DEFERRED;
        eye.set(camera);
        direction.set(x,y,z);
        key=Float.isFinite(amount)?Math.max(0,Math.min(1,amount)):0;
        if(!direction.isFinite() || direction.lengthSquared()<1e-6f){
            direction.set(0,1,0);
            key=0;
        }else direction.normalize();
        return this;
    }
    Lighting portrait(){
        mode=PORTRAIT;
        count=0;
        key=.75f;
        return this;
    }
    Lighting depthOnly(){mode=SHADOW;return this;}
}
