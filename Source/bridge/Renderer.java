package bridge;

import static org.lwjgl.opengl.GL33.*;
import java.nio.*;
import java.util.*;
import org.joml.Matrix4f;
import org.lwjgl.BufferUtils;

final class Renderer {
    private static final String VERT="""
        #version 330 core
        layout(location=0) in vec3 p;
        layout(location=1) in vec3 n;
        layout(location=2) in vec2 uv;
        layout(location=3) in ivec4 ids;
        layout(location=4) in vec4 weight;
        layout(location=5) in vec3 rest;
        uniform sampler2D bones;
        uniform mat4 clip,world,plain,oldClip;
        uniform float depth;
        uniform int vp;
        out vec3 normal,position;
        out vec2 tex;
        out float mask,removed;
        out vec4 motionNow,motionBefore;
        out vec4 stain;
        uniform float spineZ;
        mat4 bone(int i,int k) {
            return mat4(texelFetch(bones,ivec2(k,i),0),texelFetch(bones,ivec2(k+1,i),0),
                        texelFetch(bones,ivec2(k+2,i),0),texelFetch(bones,ivec2(k+3,i),0));
        }
        void main(){
            mat4 skin=mat4(0.0),prior=mat4(0.0);
            vec2 blood=vec2(0.);
            mask=0;removed=0;
            for(int j=0;j<4;j++) if(weight[j]>0){
                skin+=weight[j]*bone(ids[j],0);
                if(vp!=0)prior+=weight[j]*bone(ids[j],5);
                vec4 flags=texelFetch(bones,ivec2(4,ids[j]),0);
                blood+=weight[j]*flags.zw;
                mask+=weight[j]*flags.x;
                removed=max(removed,flags.y);
            }
            stain=vec4(rest,mix(blood.x,blood.y,smoothstep(-.011,.011,rest.z-spineZ)));
            mat3 basis=mat3(world*skin);
            vec3 transformed=abs(determinant(basis))>.0000001 ? transpose(inverse(basis))*n : basis*n;
            normal=dot(transformed,transformed)>1e-14 ? normalize(transformed) : vec3(0,1,0);
            tex=uv;
            vec4 posed=world*skin*vec4(p,1);
            position=posed.xyz;
            gl_Position=clip*posed;
            motionNow=plain*posed;
            motionBefore=oldClip*prior*vec4(p,1);
            if(vp==0) gl_Position.z+=2.0*(depth-.5);
        }
        """;
    private static final String FRAG="""
        #version 330 core
        uniform sampler2D art,adjustMask;
        uniform vec4 color,st,light,tone;
        uniform vec4 shadowColor,shadow2Color,bands,rimColor,emissionColor,matCapColor;
        uniform float strength,matBlend,capLod;
        uniform vec4 highlights;
        uniform sampler2D secondMap,secondMask,bumpMap,metalMap,smoothMap,reflectMap,envMap;
        uniform vec4 capST,capMaskST,capOpt,capFaces;
        uniform vec4 secondST,secondMaskST,secondOpt,secondFaces,secondTint,secondMix;
        uniform int secondMode;
        uniform vec4 bumpST,metalST,smoothST,reflectST,reflectTint,envTint;
        uniform vec4 finishOpt,finishMix,specOpt;
        uniform float bumpScale;
        uniform int finishMode,hasEnv;
        uniform vec3 fresnel;
        uniform int toon,matMode;
        uniform sampler2D shadowMap,rimMap,emissionMap,capMap,capMask,emissionMask;
        uniform vec4 emissionST,emissionMaskST;
        uniform vec2 glowControl;
        uniform mat4 clip;
        uniform float cutoff,alpha,lightMin,lightMax;
        uniform int vp,history,surface,writeLayer,overlay;
        in float removed;
        uniform int lightMode,lampCount;
        uniform int fxLights;
        uniform vec4 fxLamp[6],fxColor[6],fxAxis[6];
        uniform vec4 keyLight,lampPos[5];
        uniform vec3 lampColor[5],cameraPos;
        in vec3 normal,position;
        in vec2 tex;
        in float mask;
        in vec4 motionNow,motionBefore;
        in vec4 stain;
        layout(location=0) out vec4 diffuse;
        layout(location=1) out vec4 encoded;
        layout(location=2) out vec4 lighting;
        layout(location=3) out vec4 motion;
        vec3 seed(vec3 cell){
            vec3 h=fract(cell*vec3(.1031,.1030,.0973));
            h+=dot(h,h.yxz+33.33);
            return fract((h.xxy+h.yzz)*h.zyx);
        }
        float stainNoise(vec3 p){
            vec3 k=floor(p),f=fract(p);
            f=f*f*(3.-2.*f);
            vec3 a=vec3(1,0,0),b=vec3(0,1,0),c=vec3(0,0,1);
            return mix(mix(mix(seed(k).x,seed(k+a).x,f.x),mix(seed(k+b).x,seed(k+a+b).x,f.x),f.y),
                       mix(mix(seed(k+c).x,seed(k+a+c).x,f.x),mix(seed(k+b+c).x,seed(k+a+b+c).x,f.x),f.y),f.z);
        }
        float drops(vec3 p,float level,float aa){
            vec3 rnd=seed(floor(p));
            vec3 d=fract(p)-(.23+.54*rnd);
            float r=fract(dot(rnd,vec3(17.,41.,31.)));
            d.y*=.58+.42*r;
            float radius=(.035+.18*r)*smoothstep(.04,.70,level+r*.32);
            float w=clamp(aa,.014,.25);
            return (1.-smoothstep(radius-w,radius+w,length(d)))*radius/(radius+.36*w);
        }
        // The field lives on the original mesh, independent of the camera, UV
        // islands, skinning, blend shapes and lilToon texture transforms.
        vec3 splatter(vec3 base,float alphaMask,float pixel){
            vec3 p=stain.xyz+vec3(.53,.12,.91);
            float level=clamp(stain.w,0.,1.);
            float cluster=stainNoise(p*12.7);
            float edge=stainNoise(p*45.1);
            float speck=stainNoise(p*132.3);
            float field=cluster*.54+edge*.32+speck*.14;
            float threshold=.87-.36*level;
            float coverage=smoothstep(threshold-.028,threshold+.026,field);
            float scattered=drops(p*43.+edge*.2,level,pixel*29.);
            scattered=max(scattered,drops(p*104.+cluster*.4,level,pixel*71.));
            float splash=scattered*smoothstep(.34,.72,cluster+.22*level);
            float opacity=max(coverage,splash)*smoothstep(0.,.13,level)*alphaMask;
            float shade=dot(base,vec3(.25,.6,.15));
            vec3 pigment=mix(vec3(.23,.024,.026),vec3(.53,.070,.038),clamp(edge+.33*speck-.28*level,0.,1.));
            return mix(base,pigment*(.61+.56*shade)+.055*base,.93*opacity);
        }
        vec3 adjust(vec3 rgb){
            if(all(equal(tone,vec4(0,1,1,1))))return rgb;
            rgb=pow(max(rgb,vec3(.000001)),vec3(max(tone.w,.001)));
            float high=max(rgb.r,max(rgb.g,rgb.b));
            float span=high-min(rgb.r,min(rgb.g,rgb.b));
            float hue=0.0;
            if(span>.00001){
                if(high==rgb.r)hue=(rgb.g-rgb.b)/span;
                else if(high==rgb.g)hue=2.0+(rgb.b-rgb.r)/span;
                else hue=4.0+(rgb.r-rgb.g)/span;
            }
            vec3 wave=abs(fract(hue/6.0+tone.x+vec3(0,2./3.,1./3.))*6.-3.);
            return tone.z*mix(vec3(high),high*clamp(wave-1.,0.,1.),clamp(tone.y*span/max(high,.00001),0.,1.));
        }
        float band(float x,float threshold,float blur){
            float width=max(fwidth(x),max(.002,blur*.5));
            return smoothstep(threshold-width,threshold+width,x);
        }
        vec3 blendLayer(vec3 dst,vec3 src,vec3 mask,int mode){
            if(mode==1)src+=dst;
            if(mode==2)src=max(dst+src-dst*src,dst);
            if(mode==3)src*=dst;
            return mix(dst,src,clamp(mask,0.,1.));
        }
        vec2 mapUV(vec2 uv,vec4 transform){
            return uv*transform.xy+transform.zw;
        }
        vec3 unitOr(vec3 n,vec3 fallback){
            return dot(n,n)>1e-10?normalize(n):fallback;
        }
        vec3 bumpNormal(vec3 n,vec2 uv){
            if(bumpScale==0.)return n;
            vec2 uv0=mapUV(uv,bumpST);
            vec2 du=dFdx(uv0),dv=dFdy(uv0);
            vec3 a=dFdx(position),b=dFdy(position);
            float signUV=sign(du.x*dv.y-du.y*dv.x);
            vec3 t=(a*dv.y-b*du.y)*signUV;
            vec3 y=(b*du.x-a*dv.x)*signUV;
            t-=n*dot(n,t);
            if(dot(t,t)<1e-14)return n;
            t=normalize(t);
            vec3 bitangent=cross(n,t);
            if(dot(bitangent,y)<0.)bitangent=-bitangent;
            vec2 xy=(texture(bumpMap,uv0).rg*2.-1.)*bumpScale;
            return unitOr(t*xy.x+bitangent*xy.y+n*sqrt(max(0.,1.-dot(xy,xy))),n);
        }
        vec3 capLayer(vec3 dst,vec3 base,vec3 n,vec3 perturbed,vec3 eye,vec2 uv,
                      vec3 vx,vec3 vy,float shadow,float opacity,
                      sampler2D cap,sampler2D map,vec4 tint,vec4 controls,int mode,
                      vec4 transform,vec4 maskTransform,vec4 spec,vec4 faces){
            if(controls.x<=0. || (faces.y>.5 && !gl_FrontFacing))return dst;
            vec3 z=spec.w>.5 ? eye : unitOr(cross(vx,vy),eye);
            vec3 y=spec.z>.5 ? vec3(0,1,0) : vy;
            y=unitOr(y-z*dot(y,z),vy);
            vec3 x=unitOr(cross(y,z),vx);
            if(dot(x,vx)<0.)x=-x;
            vec3 m=unitOr(mix(n,perturbed,spec.y),n);
            vec2 coord=mapUV(vec2(dot(m,x),dot(m,y)),transform)*.5+.5;
            vec4 stamp=controls.w<0.?texture(cap,coord):textureLod(cap,coord,controls.w);
            vec3 mask=pow(texture(map,mapUV(uv,maskTransform)).rgb,vec3(2.2));
            float influence=controls.x*stamp.a*tint.a*(1.-shadow*controls.z);
            influence*=mix(1.,opacity,faces.x);
            vec3 color=pow(max(stamp.rgb*tint.rgb,vec3(0.)),vec3(2.2));
            color*=mix(vec3(1.),base,controls.y);
            if(mode!=3 && spec.x<1.){
                vec3 correction=1./max(light.rgb,vec3(.32));
                color*=mix(pow(correction,vec3(2.2)),vec3(1.),spec.x);
            }
            return blendLayer(dst,color,influence*mask,mode);
        }
        vec3 specLight(vec3 n,vec3 eye,vec3 l,float smoothness,vec3 f0){
            float nl=max(0.,dot(n,l));
            vec3 halfVec=unitOr(l+eye,n);
            float nh=max(0.,dot(n,halfVec));
            float rough=max(.025,(1.-smoothness)*(1.-smoothness));
            float highlight=pow(nh,1./rough);
            if(finishOpt.z>.5)return vec3(band(highlight,specOpt.x,specOpt.y)*smoothstep(0.,.18,nl));
            float sharp=min(300.,2./(rough*rough));
            float lobe=pow(nh,sharp)*min(4.,.25+.036*sharp);
            vec3 fres=mix(f0,vec3(1.),pow(1.-clamp(dot(eye,halfVec),0.,1.),5.));
            return fres*nl*lobe;
        }
        vec3 finishLayer(vec3 dst,vec3 base,vec3 n,vec3 perturbed,vec3 eye,
                         vec2 uv,float opacity,float shade){
            if(finishMode<0)return dst;
            float metal=finishMix.x*pow(texture(metalMap,mapUV(uv,metalST)).r,2.2);
            float gloss=finishMix.y*pow(texture(smoothMap,mapUV(uv,smoothST)).r,2.2);
            vec4 texel=texture(reflectMap,mapUV(uv,reflectST))*reflectTint;
            vec3 tint=pow(max(texel.rgb,vec3(0.)),vec3(2.2));
            float weight=texel.a*mix(1.,opacity,finishOpt.w);
            vec3 f0=mix(vec3(finishMix.z),base,metal);
            // A masked metal surface trades diffuse energy for reflection. Retain
            // the authored base in the parts excluded by the reflection map.
            if(finishOpt.y>.5)dst*=1.-metal*clamp(weight*tint,0.,1.);
            if(finishOpt.x>.5){
                vec3 normal=unitOr(mix(n,perturbed,specOpt.z),n);
                vec3 key=keyLight.xyz;
                if(lightMode==3){
                    vec3 x=normalize(vec3(clip[0].x,clip[1].x,clip[2].x));
                    vec3 y=normalize(vec3(clip[0].y,clip[1].y,clip[2].y));
                    key=normalize(.65*eye-.46*x+.72*y);
                }
                float power=lightMode==2?mix(.14,1.,keyLight.w):max(.28,keyLight.w);
                vec3 amount=specLight(normal,eye,key,gloss,f0)*power;
                for(int i=0;i<lampCount;i++){
                    vec3 d=lampPos[i].xyz-position;
                    float att=max(0.,1.-length(d)/max(lampPos[i].w,.001));
                    amount+=specLight(normal,eye,unitOr(d,key),gloss,f0)*lampColor[i]*att;
                }
                dst=blendLayer(dst,tint,amount*weight*(1.-shade),finishMode);
            }
            if(finishOpt.y>.5){
                vec3 normal=unitOr(mix(n,perturbed,specOpt.w),n);
                vec3 reflected=reflect(-eye,normal);
                float edge=pow(1.-clamp(dot(normal,eye),0.,1.),4.);
                vec3 fres=mix(f0,vec3(min(1.,gloss+.04+metal)),edge);
                vec3 environment;
                if(hasEnv!=0){
                    float longitude=dot(reflected.xz,reflected.xz)<1e-10?0.:atan(reflected.x,reflected.z);
                    vec2 uvEnv=vec2(longitude/6.2831853,asin(clamp(reflected.y,-1.,1.))/3.14159265)+.5;
                    float h=float(textureSize(envMap,0).y);
                    float roughMip=(1.-gloss)*max(0.,log2(h)-1.);
                    float screenMip=log2(max(1.,.32*h*length(fwidth(reflected))));
                    float mip=min(max(roughMip,screenMip),max(0.,log2(h)-1.));
                    float margin=min(.5,exp2(mip)*.5/h);
                    uvEnv.y=clamp(uvEnv.y,margin,1.-margin);
                    vec3 enc=textureLod(envMap,uvEnv,mip).rgb;
                    environment=enc/max(vec3(.02),1.-enc);
                    environment*=pow(max(envTint.rgb,vec3(0.)),vec3(2.2));
                }else{
                    float up=smoothstep(-.5,.7,reflected.y);
                    float sun=pow(max(dot(reflected,keyLight.xyz),0.),mix(3.,36.,gloss));
                    environment=mix(vec3(.14,.13,.12),vec3(.67,.76,.87),up);
                    environment+=sun*keyLight.w;
                }
                vec3 amount=fres*weight*mix(.35,1.,gloss);
                dst=blendLayer(dst,environment*tint,amount,finishMode);
            }
            return dst;
        }
        vec3 shadeLil(vec3 albedo,vec3 n,vec2 uv,float lightness,float tintWeight,vec3 toEye,float opacity){
            vec3 vx=normalize(vec3(clip[0].x,clip[1].x,clip[2].x));
            vec3 vy=normalize(vec3(clip[0].y,clip[1].y,clip[2].y));
            float facing=clamp(abs(dot(n,toEye)),0.,1.);
            float amount=(1.-band(lightness,bands.x,bands.y))*strength*pow(texture(shadowMap,uv).r,2.2)*tintWeight;
            float secondary=(1.-band(lightness,bands.z,bands.w))*strength;
            vec3 tint=mix(vec3(1.),shadowColor.rgb,shadowColor.a*amount);
            tint=mix(tint,shadow2Color.rgb,shadow2Color.a*secondary*amount);
            vec3 result=pow(max(albedo*tint,vec3(0.)),vec3(2.2));
            // Match lilToon's source color before any lighting or MatCap is added.
            vec3 base=pow(max(albedo,vec3(0.)),vec3(2.2));
            float occluded=clamp(amount,0.,1.);
            vec2 mappedUV=mapUV(uv,st);
            vec3 perturbed=bumpNormal(n,mappedUV);
            result=finishLayer(result,base,n,perturbed,toEye,mappedUV,opacity,occluded);
            result=capLayer(result,base,n,perturbed,toEye,mappedUV,vx,vy,occluded,opacity,
                capMap,capMask,matCapColor,vec4(matBlend,highlights.x,highlights.z,capLod),
                matMode,capST,capMaskST,capOpt,capFaces);
            if(secondMix.x>0.)
                result=capLayer(result,base,n,perturbed,toEye,mappedUV,vx,vy,occluded,opacity,
                    secondMap,secondMask,secondTint,secondMix,secondMode,secondST,secondMaskST,secondOpt,secondFaces);
            if(rimColor.a>0.0){
                vec4 edge=texture(rimMap,uv)*rimColor;
                float rim=band(pow(1.-facing,max(.02,fresnel.z)),fresnel.x,fresnel.y);
                vec3 edgeColor=pow(max(edge.rgb,vec3(0.)),vec3(2.2))*mix(vec3(1.),base,highlights.y);
                result+=edgeColor*rim*edge.a*.46*(1.-occluded*highlights.w);
            }
            return pow(max(result,vec3(0.)),vec3(1./2.2));
        }
        vec3 directLight(vec3 n,out float response){
            float energy=0.,facing=0.;
            vec3 sum=vec3(0.);
            for(int i=0;i<lampCount;i++){
                vec3 delta=lampPos[i].xyz-position;
                float d=max(length(delta),.001);
                float attenuation=max(0.,1.-d/max(lampPos[i].w,.001));
                vec3 radiance=lampColor[i]*attenuation;
                float diffuseTerm=smoothstep(-.34,1.,dot(n,delta/d));
                float intensity=dot(radiance,vec3(.213,.715,.072));
                facing+=intensity*diffuseTerm;
                energy+=intensity;
                sum+=radiance*(.15+.85*diffuseTerm);
            }
            float sun=.5+.5*dot(n,keyLight.xyz);
            response=(keyLight.w*sun+facing+.055)/(keyLight.w+energy+.1);
            return sum;
        }
        void main(){
            vec3 plane=cross(dFdx(position),dFdy(position));
            float pixel=max(length(dFdx(stain.xyz)),length(dFdy(stain.xyz)));
            vec3 away=vec3(clip[0].z,clip[1].z,clip[2].z);
            vec3 wAxis=vec3(clip[0].w,clip[1].w,clip[2].w);
            vec3 eyeVector=lightMode==2 && dot(wAxis,wAxis)>1e-8 ? cameraPos-position : -away;
            vec3 toEye=eyeVector*inversesqrt(max(dot(eyeVector,eyeVector),1e-14));
            vec3 v=normalize(normal+vec3(.000001));
            // Use the visible side of thin geometry, including mirrored placements.
            if(lightMode!=0 && dot(plane,v)*dot(plane,toEye)<0.)v=-v;
            vec4 c=texture(art,tex*st.xy+st.zw);
            if(removed>0.) discard;
            c.a=clamp(c.a*color.a,0.,1.);
            if(surface!=0){
                if(c.a<=.0001 || (cutoff>=0.0 && c.a<cutoff))discard;
            }
            // Alpha-textured, depth-writing surfaces can be partially transparent even
            // in the middle of a solid mesh. Keep them in the same lighting pass.
            if(surface>=2){
                bool coverage=writeLayer==2 && color.a>=.998 && c.a>=.35 && surface==2;
                bool solid=writeLayer!=0 && c.a>=.998 && surface!=3;
                if(vp==1 && (overlay==0 ? !solid : solid || !coverage))discard;
                if(vp==2 && (solid || coverage))discard;
                if(lightMode==4 && (c.a<.5 || surface==3))discard;
            }
            if(lightMode==4)return;
            if(overlay==1){
                diffuse=vec4(0.,0.,0.,31./255.);
                encoded=vec4(0.);lighting=vec4(0.);motion=vec4(0.);
                return;
            }
            c.rgb=mix(c.rgb,adjust(c.rgb),texture(adjustMask,tex*st.xy+st.zw).r)*color.rgb;
            if(stain.w>.0001 && surface!=3)
                c.rgb=splatter(c.rgb,surface==2?smoothstep(.32,.90,c.a):1.,pixel);
            float response;
            vec3 direct=directLight(v,response);
            float soften=smoothstep(.28,.85,mask);
            float tintWeight=1.;
            if(lightMode==2){
                // The deferred pass already evaluates lamps, daylight, contact shadows and AO.
                tintWeight=.22*keyLight.w*(1.-soften*.7);
            }else if(lightMode==3){
                vec3 sx=normalize(vec3(clip[0].x,clip[1].x,clip[2].x));
                vec3 sy=normalize(vec3(clip[0].y,clip[1].y,clip[2].y));
                response=.5+.5*dot(v,normalize(.65*toEye-.46*sx+.72*sy));
                tintWeight=.55;
            }else if(lightMode==1){
                tintWeight=.60-.20*soften;
            }
            vec3 emission=vec3(0.);
            if(toon!=0){
                vec3 albedo=c.rgb;
                c.rgb=shadeLil(c.rgb,v,tex,response,tintWeight,toEye,surface>=2?c.a:1.);
                if(emissionColor.a>0.){
                    vec4 glow=texture(emissionMap,tex*emissionST.xy+emissionST.zw)*emissionColor;
                    glow*=texture(emissionMask,tex*emissionMaskST.xy+emissionMaskST.zw);
                    glow.rgb*=mix(vec3(1.),albedo,glowControl.x);
                    vec3 energy=pow(max(glow.rgb,vec3(0.)),vec3(2.2))*glow.a;
                    energy*=1.-glowControl.y*clamp(light.rgb+direct,0.,1.);
                    vec3 linear=pow(max(c.rgb,vec3(0.)),vec3(2.2));
                    emission=pow(max(linear+energy,vec3(0.)),vec3(1./2.2))-c.rgb;
                }
            }
            for(int i=0;i<fxLights;i++){
                vec3 diff=fxLamp[i].xyz-position;
                float d=length(diff);
                vec3 L=diff/max(.0001,d);
                float cone=fxAxis[i].w< -1.?1.:smoothstep(fxAxis[i].w, max(fxColor[i].w,fxAxis[i].w+.00001),dot(-L,fxAxis[i].xyz));
                float att=clamp(1.-d/max(.001,fxLamp[i].w),0.,1.);
                emission+=c.rgb*fxColor[i].rgb*(.65*cone*att*att*(.14+.86*max(0.,dot(v,L))));
            }
            if(vp==2){
                // Viewpoint's translucent target expects weighted colour, opacity and distance.
                float a=c.a*alpha;
                float dist=length(cameraPos-position);
                float contribution=a*inversesqrt(max(.01,dist));
                vec3 lit=c.rgb*clamp(light.rgb,vec3(lightMin),vec3(lightMax))+emission;
                diffuse=vec4(lit,1.)*contribution;
                encoded=vec4(a);
                lighting=vec4(dist,1.,0.,0.)*(a*a);
                motion=vec4(0.);
            }else if(vp==1){
                vec3 oct=v/max(.00001,dot(abs(v),vec3(1.0)));
                vec2 xy=oct.z<0 ? (1.0-abs(oct.yx))*mix(vec2(-1.),vec2(1.),step(vec2(0.),oct.xy)) : oct.xy;
                encoded=vec4(xy*.5+.5,step(1.,light.a),1.);
                lighting=vec4(clamp(light.rgb,vec3(lightMin),vec3(lightMax)),light.a);
                motion=vec4(0);
                if(history!=0 && motionNow.w>.0001 && motionBefore.w>.0001)
                    motion=vec4((motionNow.xy/motionNow.w-motionBefore.xy/motionBefore.w)*.5,motionBefore.w,1.);
                diffuse=vec4(clamp(c.rgb+emission,0.,1.),overlay==2?c.a:31.0/255.0);
            }else{
                vec3 illum=clamp(light.rgb*1.13+.095,.10,1.);
                if(lightMode==1){
                    float wrap=mix(.77,.88,soften);
                    vec3 ambient=max(vec3(.026),light.rgb*1.09+.018);
                    float day=mix(wrap,1.04,smoothstep(.09,.89,response));
                    illum=pow(min(pow(ambient*day,vec3(2.2))+.70*direct,vec3(1.28)),vec3(1./2.2));
                }else if(lightMode==3){
                    float key=smoothstep(.12,.92,response);
                    illum=mix(vec3(.73,.75,.81),vec3(1.05,1.025,1.),key);
                    illum=mix(illum,vec3(.97),soften*.25);
                }else if(toon==0)illum*=.81+.19*smoothstep(.3,.76,response);
                diffuse=vec4(c.rgb*clamp(illum,vec3(lightMin),vec3(lightMax))+emission,alpha*(surface>=2?c.a:1.));
            }
        }
        """;

    // Generate whole-triangle visibility once. Filtering fragments by interpolated
    // weights left parts of the face and hair visible from inside the head.
    static BitSet headVertices(ByteBuffer vertices,boolean[] head){
        var mask=new BitSet();
        for(int at=0;at<vertices.limit();at+=64){
            for(int k=0;k<16;k+=4){
                if(vertices.getFloat(at+48+k)>0 && head[vertices.getInt(at+32+k)]){
                    mask.set(at/64);
                    break;
                }
            }
        }
        return mask;
    }
    static IntBuffer withoutHead(ByteBuffer indices,BitSet head){
        if(head.isEmpty())return null;
        IntBuffer out=null;
        for(int j=0;j<indices.limit();j+=12){
            int a=indices.getInt(j),b=indices.getInt(j+4),c=indices.getInt(j+8);
            if(head.get(a) || head.get(b) || head.get(c)){
                if(out==null){
                    out=BufferUtils.createIntBuffer(indices.remaining()/4);
                    for(int k=0;k<j;k+=4)out.put(indices.getInt(k));
                }
            }else if(out!=null)out.put(a).put(b).put(c);
        }
        return out==null?null:out.flip();
    }
    private static final class Geometry {
        int vao,vbo,rest;
        int[] ebo,eyeBuffer,eyeCount;
        void prepareEye(Pack.Mesh mesh,boolean[] head){
            var mask=headVertices(mesh.vertices(),head);
            eyeBuffer=new int[ebo.length];eyeCount=new int[ebo.length];
            for(int i=0;i<ebo.length;i++){
                var indices=mesh.parts()[i].indices();
                var subset=withoutHead(indices,mask);
                eyeCount[i]=subset==null?indices.remaining()/4:subset.remaining();
                if(subset==null || !subset.hasRemaining())continue;
                eyeBuffer[i]=glGenBuffers();
                glBindBuffer(GL_ELEMENT_ARRAY_BUFFER,eyeBuffer[i]);
                glBufferData(GL_ELEMENT_ARRAY_BUFFER,subset,GL_STATIC_DRAW);
            }
        }
        ByteBuffer pixels;
        float[] weights;
        Geometry(Pack.Mesh mesh,FxGraph.Morph[] shapes){
            vao=glGenVertexArrays();glBindVertexArray(vao);
            vbo=glGenBuffers();glBindBuffer(GL_ARRAY_BUFFER,vbo);
            boolean dynamic=shapes!=null && shapes.length>0;
            if(dynamic){
                weights=new float[shapes.length];pixels=direct(mesh.vertices());
                glBufferData(GL_ARRAY_BUFFER,pixels,GL_DYNAMIC_DRAW);
            }else glBufferData(GL_ARRAY_BUFFER,nativeBuffer(mesh.vertices()),GL_STATIC_DRAW);
            for(int k=0;k<5;k++)glEnableVertexAttribArray(k);
            glVertexAttribPointer(0,3,GL_FLOAT,false,64,0L);
            glVertexAttribPointer(1,3,GL_FLOAT,false,64,12L);
            glVertexAttribPointer(2,2,GL_FLOAT,false,64,24L);
            glVertexAttribIPointer(3,4,GL_INT,64,32L);
            glVertexAttribPointer(4,4,GL_FLOAT,false,64,48L);
            if(dynamic){
                var source=mesh.vertices().duplicate().order(ByteOrder.LITTLE_ENDIAN);
                var points=BufferUtils.createFloatBuffer(source.remaining()/64*3);
                for(int j=0;j<source.limit();j+=64)
                    points.put(source.getFloat(j)).put(source.getFloat(j+4)).put(source.getFloat(j+8));
                rest=glGenBuffers();glBindBuffer(GL_ARRAY_BUFFER,rest);
                glBufferData(GL_ARRAY_BUFFER,points.flip(),GL_STATIC_DRAW);
            }
            glEnableVertexAttribArray(5);
            glVertexAttribPointer(5,3,GL_FLOAT,false,dynamic?12:64,0L);
            ebo=new int[mesh.parts().length];
            for(int i=0;i<ebo.length;i++){
                var indices=mesh.parts()[i].indices();
                if(!indices.hasRemaining())continue;
                ebo[i]=glGenBuffers();
                glBindBuffer(GL_ELEMENT_ARRAY_BUFFER,ebo[i]);
                glBufferData(GL_ELEMENT_ARRAY_BUFFER,nativeBuffer(indices),GL_STATIC_DRAW);
            }
        }
        void apply(Pack.Mesh mesh,FxGraph.Morph[] shapes,float[] values){
            if(weights==null)return;
            boolean changes=false;
            for(int i=0;i<weights.length;i++){
                float v=values[shapes[i].channel()];
                if(Math.abs(weights[i]-v)>.0001f){changes=true;weights[i]=v;}
            }
            if(!changes)return;
            pixels.clear().put(mesh.vertices().duplicate()).flip();
            for(int i=0;i<weights.length;i++){
                if(weights[i]==0)continue;
                var frames=shapes[i].frames();
                int hi=1;
                while(hi<frames.length-1 && weights[i]>frames[hi].weight())hi++;
                var a=frames[hi-1];var b=frames[hi];
                float blend=(weights[i]-a.weight())/(b.weight()-a.weight());
                delta(a,1-blend);delta(b,blend);
            }
            glBindBuffer(GL_ARRAY_BUFFER,vbo);
            glBufferSubData(GL_ARRAY_BUFFER,0L,pixels);
        }
        void delta(FxGraph.Frame frame,float v){
            if(v==0)return;
            int k=0;
            for(int id:frame.vertex()){
                int offset=id*64;
                for(int j=0;j<24;j+=4){
                    int p=offset+j;
                    pixels.putFloat(p,pixels.getFloat(p)+frame.delta()[k++]*v);
                }
            }
        }
        void dispose(){
            glDeleteVertexArrays(vao);glDeleteBuffers(vbo);
            if(rest!=0)glDeleteBuffers(rest);
            for(int id:ebo)if(id!=0)glDeleteBuffers(id);
            if(eyeBuffer!=null)for(int id:eyeBuffer)if(id!=0)glDeleteBuffers(id);
        }
    }
    private Geometry[] geometry;
    private DrawOrder order;
    private static final class Blending {
        final boolean indexed=org.lwjgl.opengl.GL.getCapabilities().OpenGL40;
        final boolean enabled=glIsEnabledi(GL_BLEND,0);
        final int src=glGetInteger(GL_BLEND_SRC_RGB),dst=glGetInteger(GL_BLEND_DST_RGB),
            sa=glGetInteger(GL_BLEND_SRC_ALPHA),da=glGetInteger(GL_BLEND_DST_ALPHA),
            rgb=glGetInteger(GL_BLEND_EQUATION_RGB),alpha=glGetInteger(GL_BLEND_EQUATION_ALPHA);
        private void mode(int a,int b,int c,int d,int eq,int eqA){
            if(indexed){
                org.lwjgl.opengl.GL40.glBlendFuncSeparatei(0,a,b,c,d);
                org.lwjgl.opengl.GL40.glBlendEquationSeparatei(0,eq,eqA);
            }else{
                glBlendFuncSeparate(a,b,c,d);
                glBlendEquationSeparate(eq,eqA);
            }
        }
        void over(boolean additive){
            glEnablei(GL_BLEND,0);
            mode(GL_SRC_ALPHA,additive?GL_ONE:GL_ONE_MINUS_SRC_ALPHA,GL_ONE,GL_ONE_MINUS_SRC_ALPHA,GL_FUNC_ADD,GL_FUNC_ADD);
        }
        void coverage(boolean mark){
            glEnablei(GL_BLEND,0);
            if(mark)mode(GL_ZERO,GL_ONE,GL_ONE,GL_ZERO,GL_FUNC_ADD,GL_FUNC_ADD);
            else mode(GL_SRC_ALPHA,GL_ONE_MINUS_SRC_ALPHA,GL_ZERO,GL_ONE,GL_FUNC_ADD,GL_FUNC_ADD);
        }
        void restore(){
            mode(src,dst,sa,da,rgb,alpha);
            if(!enabled)glDisablei(GL_BLEND,0);
        }
    }
    private Pack source;
    private int program,table;
    private int[] textures;
    private byte[] coverage;
    private FloatBuffer scratchMatrices;
    private final Lighting neutral=new Lighting();
    private static final class History {
        final Matrix4f previous=new Matrix4f();
        final FloatBuffer matrices;
        long time;
        boolean first;
        History(int nodes){matrices=BufferUtils.createFloatBuffer(36*nodes);}
    }
    private final Map<Rig,History> histories=new WeakHashMap<>();
    private final Matrix4f current=new Matrix4f();
    private final FloatBuffer uniform=BufferUtils.createFloatBuffer(16);
    private final Map<String,Integer> locations=new HashMap<>();
    private static final String[] maps={"art","bones","shadowMap","rimMap","emissionMap","capMap","capMask","adjustMask","emissionMask",
        "secondMap","secondMask","bumpMap","metalMap","smoothMap","reflectMap","envMap"};
    private final int[] saved=new int[maps.length],samplers=new int[maps.length];
    private void texture(int unit,int id){
        glActiveTexture(GL_TEXTURE0+unit);
        if(textures[id+1]==0){
            textures[id+1]=glGenTextures();
            glBindTexture(GL_TEXTURE_2D,textures[id+1]);
            Pack.Image img=id<0?new Pack.Image(1,1,ByteBuffer.wrap(new byte[]{-1,-1,-1,-1})):source.images[id];
            glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA8,img.width(),img.height(),0,GL_RGBA,GL_UNSIGNED_BYTE,nativeBuffer(img.pixels()));
            glGenerateMipmap(GL_TEXTURE_2D);
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_LINEAR_MIPMAP_LINEAR);
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_LINEAR);
        }else glBindTexture(GL_TEXTURE_2D,textures[id+1]);
    }
    private int depthLayer(Pack.Part part){
        if(!part.writeDepth())return 0;
        int id=part.texture();
        if(part.mode()!=Pack.BLEND || id<0)return 1;
        if(coverage[id]==0){
            var image=source.images[id];
            ByteBuffer pixels=image.pixels();
            int nx=Math.min(64,image.width()),ny=Math.min(64,image.height());
            int visible=0,opaque=0,partial=0;
            for(int iy=0;iy<ny;iy++)for(int ix=0;ix<nx;ix++){
                int x=(2*ix+1)*image.width()/(2*nx);
                int y=(2*iy+1)*image.height()/(2*ny);
                int a=pixels.get((y*image.width()+x)*4+3)&255;
                if(a>0)visible++;
                if(a>=253)opaque++;
                if(a>=89 && a<255)partial++;
            }
            coverage[id]=(byte)(opaque>0 && partial>0 && opaque*2>=visible?2:1);
        }
        return coverage[id];
    }
    private void material(Pack.Toon t){
        glUniform1i(loc("toon"),t==null?0:1);
        if(t==null)return;
        glUniform1f(loc("strength"),t.strength());
        glUniform4fv(loc("shadowColor"),t.shadow());
        glUniform4fv(loc("shadow2Color"),t.shadow2());
        glUniform4fv(loc("bands"),t.bands());
        glUniform4fv(loc("rimColor"),t.rim());
        glUniform3fv(loc("fresnel"),t.fresnel());
        glUniform4fv(loc("emissionColor"),t.emission());
        var glow=t.glow();
        glUniform4fv(loc("emissionST"),glow.mapST());
        glUniform4fv(loc("emissionMaskST"),glow.maskST());
        glUniform2f(loc("glowControl"),glow.main(),glow.fluorescence());
        texture(8,glow.mask());
        glUniform4fv(loc("matCapColor"),t.cap());
        glUniform1f(loc("matBlend"),t.matCap()<0?0:t.blend());
        glUniform1i(loc("matMode"),t.mode());
        var h=t.highlights();
        glUniform4f(loc("highlights"),h.capMain(),h.rimMain(),h.capShadow(),h.rimShadow());
        glUniform1f(loc("capLod"),h.lod());
        texture(2,t.shadowMask());texture(3,t.rimMask());texture(4,t.emissionTex());
        texture(5,t.matCap());texture(6,t.capMask());
        Pack.Surface s=t.surface();
        if(t.matCap()>=0)cap(false,s==null?null:s.first());
        boolean normal=s!=null && s.bump()>=0;
        glUniform1f(loc("bumpScale"),normal?s.scale():0);
        if(normal){
            texture(11,s.bump());
            glUniform4fv(loc("bumpST"),s.bumpST());
        }
        var c=s==null?null:s.second();
        if(c!=null && c.map()>=0){
            texture(9,c.map());texture(10,c.mask());
            glUniform4fv(loc("secondTint"),c.color());
            glUniform4f(loc("secondMix"),c.blend(),c.main(),c.shadow(),c.lod());
            glUniform1i(loc("secondMode"),c.mode());
            cap(true,c.settings());
        }else glUniform4f(loc("secondMix"),0,0,0,0);
        var f=s==null?null:s.finish();
        glUniform1i(loc("finishMode"),f==null?-1:f.mode());
        if(f==null)return;
        glUniform4f(loc("finishOpt"),f.specular()?1:0,f.environment()?1:0,f.toon()?1:0,f.opacity()?1:0);
        glUniform4f(loc("finishMix"),f.metal(),f.smooth(),f.reflectance(),0);
        glUniform4f(loc("specOpt"),f.border(),f.blur(),f.specNormal(),f.envNormal());
        glUniform4fv(loc("reflectTint"),f.tint());
        texture(12,f.metalMap().texture());glUniform4fv(loc("metalST"),f.metalMap().st());
        texture(13,f.smoothMap().texture());glUniform4fv(loc("smoothST"),f.smoothMap().st());
        texture(14,f.colorMap().texture());glUniform4fv(loc("reflectST"),f.colorMap().st());
        glUniform1i(loc("hasEnv"),f.cube()<0?0:1);
        if(f.cube()>=0){
            texture(15,f.cube());
            glUniform4fv(loc("envTint"),f.cubeColor());
        }
    }
    private void cap(boolean second,Pack.CapSettings c){
        int tex=loc(second?"secondST":"capST"),mask=loc(second?"secondMaskST":"capMaskST");
        int opt=loc(second?"secondOpt":"capOpt"),face=loc(second?"secondFaces":"capFaces");
        if(c==null){
            glUniform4f(tex,1,1,0,0);glUniform4f(mask,1,1,0,0);
            glUniform4f(opt,1,0,0,0);glUniform4f(face,0,0,0,0);
        }else{
            glUniform4fv(tex,c.st());glUniform4fv(mask,c.maskST());
            glUniform4f(opt,c.lighting(),c.normal(),c.upright()?1:0,c.perspective()?1:0);
            glUniform4f(face,c.opacity()?1:0,c.frontOnly()?1:0,0,0);
        }
    }
    private void property(String name,float[] values,Animation fx,int mesh,int key){
        glUniform4f(loc(name),fx.property(mesh,key,values[0]),fx.property(mesh,key+1,values[1]),
            fx.property(mesh,key+2,values[2]),fx.property(mesh,key+3,values[3]));
    }
    private int loc(String s){ return locations.computeIfAbsent(s,x->glGetUniformLocation(program,x)); }
    private static int shader(int type,String code) {
        int id=glCreateShader(type);
        glShaderSource(id,code); glCompileShader(id);
        if(glGetShaderi(id,GL_COMPILE_STATUS)==0)throw new IllegalStateException(glGetShaderInfoLog(id));
        return id;
    }
    private static ByteBuffer direct(ByteBuffer data) {
        ByteBuffer buf=BufferUtils.createByteBuffer(data.remaining());
        return buf.put(data.duplicate()).flip();
    }
    private static ByteBuffer nativeBuffer(ByteBuffer b){return b.isDirect()?b:direct(b);}
    void dispose(){
        if(sprites!=null){sprites.dispose();sprites=null;}
        if(program==0)return;
        if(geometry!=null)for(Geometry g:geometry)if(g!=null)g.dispose();
        if(textures!=null)for(int id:textures)if(id!=0)glDeleteTextures(id);
        if(table!=0)glDeleteTextures(table);
        glDeleteProgram(program);
        locations.clear();histories.clear();table=program=0;
        textures=null;coverage=null;source=null;geometry=null;scratchMatrices=null;order=null;
    }
    private void upload(Pack pack){
        int vs=shader(GL_VERTEX_SHADER,VERT), fs=shader(GL_FRAGMENT_SHADER,FRAG);
        program=glCreateProgram();
        glAttachShader(program,vs); glAttachShader(program,fs);
        glLinkProgram(program);
        glDeleteShader(vs); glDeleteShader(fs);
        if(glGetProgrami(program,GL_LINK_STATUS)==0)throw new IllegalStateException(glGetProgramInfoLog(program));
        textures=new int[pack.images.length+1];
        coverage=new byte[pack.images.length];
        source=pack;
        order=new DrawOrder(pack);
        geometry=new Geometry[pack.meshes.length];
        table=glGenTextures();
        glBindTexture(GL_TEXTURE_2D,table);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_NEAREST);
        glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA32F,9,pack.nodes.length,0,GL_RGBA,GL_FLOAT,0L);

        scratchMatrices=BufferUtils.createFloatBuffer(36*pack.nodes.length);

    }

    void draw(Rig rig,Matrix4f clip,Matrix4f world,boolean vp,boolean first,float depth,
              float alpha,float red,float green,float blue,boolean outside){
        draw(rig,clip,world,vp,first,depth,alpha,red,green,blue,outside?1:0,clip);
    }
    void draw(Rig rig,Matrix4f clip,Matrix4f world,boolean vp,boolean first,float depth,
              float alpha,float red,float green,float blue,float sky,Matrix4f plain){
        draw(rig,clip,world,vp,first,depth,alpha,red,green,blue,sky,plain,neutral);
    }
    void draw(Rig rig,Matrix4f clip,Matrix4f world,boolean vp,boolean first,float depth,
              float alpha,float red,float green,float blue,float sky,Matrix4f plain,Lighting scene){
        render(rig,clip,world,vp,first,depth,alpha,red,green,blue,sky,plain,scene,false);
    }
    boolean hasGlass(){return order!=null && order.glass;}
    private SpritePass sprites;
    private final class SpritePass {
        private static final String VS="""
            #version 330 core
            layout(location=0) in vec3 center;
            layout(location=1) in vec2 corner;
            layout(location=2) in float size;
            layout(location=3) in vec4 tint;
            uniform mat4 projection,model;
            uniform float bias;
            out vec2 uv;
            out vec4 rgba;
            out vec3 point;
            void main(){
                vec4 p=model*vec4(center,1.);
                point=p.xyz;
                gl_Position=projection*p;
                mat3 rows=transpose(mat3(projection));
                vec2 scale=vec2(length(rows[0]),length(rows[1]))*length(model[0].xyz);
                gl_Position.xy+=corner*min(size*scale*.5,vec2(abs(gl_Position.w)*.42));
                gl_Position.z+=bias;
                uv=corner*.5+.5;
                rgba=tint;
            }
            """;
        private static final String FS="""
            #version 330 core
            in vec2 uv;
            in vec4 rgba;
            in vec3 point;
            uniform sampler2D atlas;
            uniform int hasImage,vp,additive;
            uniform vec3 eye;
            layout(location=0) out vec4 diffuse;
            layout(location=1) out vec4 encoded;
            layout(location=2) out vec4 lighting;
            layout(location=3) out vec4 motion;
            void main(){
                vec4 c=rgba;
                if(hasImage==1)c*=texture(atlas,uv);
                else c.a*=1.-smoothstep(.04,.50,length(uv-.5));
                if(c.a<.002)discard;
                if(vp==1){
                    float d=length(eye-point);
                    float a=c.a*smoothstep(.09,.25,d);
                    float weight=a*inversesqrt(max(.01,d));
                    diffuse=vec4(c.rgb*(additive==1?1.5:1.),1.)*weight;
                    encoded=vec4(a);
                    lighting=vec4(d,1.,0.,0.)*(a*a);
                    motion=vec4(0.);
                }else diffuse=c;
            }
            """;
        private final FloatBuffer data=BufferUtils.createFloatBuffer(Effects.CAP*60);
        private final Effects.Particle[] sorted=new Effects.Particle[Effects.CAP];
        private final int[] corner={-1,-1,1,-1,1,1,-1,-1,1,1,-1,1};
        private final int id,vao,buffer;
        private final Matrix4f mvp=new Matrix4f();
        private boolean reverse;
        private final Comparator<Effects.Particle> byDepth=(a,b)->reverse?Float.compare(a.z,b.z):Float.compare(b.z,a.z);
        SpritePass(){
            int v=shader(GL_VERTEX_SHADER,VS),f=shader(GL_FRAGMENT_SHADER,FS);
            id=glCreateProgram();
            glAttachShader(id,v);glAttachShader(id,f);glLinkProgram(id);
            glDeleteShader(v);glDeleteShader(f);
            if(glGetProgrami(id,GL_LINK_STATUS)==0)throw new IllegalStateException(glGetProgramInfoLog(id));
            vao=glGenVertexArrays();buffer=glGenBuffers();
            glBindVertexArray(vao);glBindBuffer(GL_ARRAY_BUFFER,buffer);
            glVertexAttribPointer(0,3,GL_FLOAT,false,40,0L);
            glVertexAttribPointer(1,2,GL_FLOAT,false,40,12L);
            glVertexAttribPointer(2,1,GL_FLOAT,false,40,20L);
            glVertexAttribPointer(3,4,GL_FLOAT,false,40,24L);
            for(int i=0;i<4;i++)glEnableVertexAttribArray(i);
        }
        int uniformId(String key){return glGetUniformLocation(id,key);}
        void dispose(){glDeleteProgram(id);glDeleteBuffers(buffer);glDeleteVertexArrays(vao);}
        void draw(Effects effects,Matrix4f projection,Matrix4f model,float depth,float opacity,Lighting lights,boolean vp,Blending blend,boolean[] hide){
            glDisable(GL_CULL_FACE);glDepthMask(false);glUseProgram(id);
            glBindVertexArray(vao);glBindBuffer(GL_ARRAY_BUFFER,buffer);
            glUniformMatrix4fv(uniformId("projection"),false,projection.get(uniform));
            glUniformMatrix4fv(uniformId("model"),false,model.get(uniform));
            glUniform1f(uniformId("bias"),vp?0:2*(depth-.5f));
            glUniform1i(uniformId("atlas"),0);glUniform1i(uniformId("vp"),vp?1:0);
            glUniform3f(uniformId("eye"),lights.eye.x,lights.eye.y,lights.eye.z);
            projection.mul(model,mvp);
            int n=0;
            for(int i=0;i<effects.count;i++){
                var p=effects.sprites[i];var t=p.point;
                if(hide!=null && hide[source.effects.emitters[p.source].node])continue;
                if(p.width<=.00001f || !t.isFinite() || t.lengthSquared()>256 || p.rgba[3]<=.001f)continue;
                float w=mvp.m03()*t.x+mvp.m13()*t.y+mvp.m23()*t.z+mvp.m33();
                if(w<.0001f)continue;
                p.z=(mvp.m02()*t.x+mvp.m12()*t.y+mvp.m22()*t.z+mvp.m32())/w;
                sorted[n++]=p;
            }
            int func=glGetInteger(GL_DEPTH_FUNC);
            reverse=func==GL_GREATER || func==GL_GEQUAL;
            Arrays.sort(sorted,0,n,byDepth);
            data.clear();
            for(int i=0;i<n;i++){
                var q=sorted[i];
                for(int j=0;j<12;j+=2){
                    data.put(q.point.x).put(q.point.y).put(q.point.z).put(corner[j]).put(corner[j+1]).put(q.width);
                    for(int k=0;k<3;k++)data.put(Math.max(0,Math.min(2,q.rgba[k])));
                    data.put(Math.max(0,Math.min(1,q.rgba[3]))*opacity);
                }
            }
            if(n==0)return;
            glBufferData(GL_ARRAY_BUFFER,data.flip(),GL_STREAM_DRAW);
            var emitters=source.effects.emitters;
            for(int i=0;i<n;){
                var e=emitters[sorted[i].source];
                int j=i+1;
                while(j<n){
                    var next=emitters[sorted[j].source];
                    if(next.image!=e.image || next.add!=e.add)break;
                    j++;
                }
                if(!vp)blend.over(e.add);
                glUniform1i(uniformId("hasImage"),e.image>=0?1:0);
                glUniform1i(uniformId("additive"),e.add?1:0);
                texture(0,e.image);
                glDrawArrays(GL_TRIANGLES,6*i,6*(j-i));i=j;
            }
            Arrays.fill(sorted,0,n,null);
        }
    }
    void glass(Rig rig,Matrix4f clip,Matrix4f world,boolean first,float r,float g,float b,float sky,Lighting scene){
        render(rig,clip,world,true,first,.5f,1,r,g,b,sky,clip,scene,true);
    }
    private void render(Rig rig,Matrix4f clip,Matrix4f world,boolean vp,boolean first,float depth,
              float alpha,float red,float green,float blue,float sky,Matrix4f plain,Lighting scene,boolean glass){
        long now=System.nanoTime();
        if(source!=null && source!=rig.pack)dispose();
        History h=vp&&!glass?histories.computeIfAbsent(rig,k->new History(k.pose.length)):null;
        boolean history=h!=null && h.first==first && h.time!=0 && now-h.time<250000000L;
        plain.mul(world,current);
        int prog=glGetInteger(GL_CURRENT_PROGRAM),vao=glGetInteger(GL_VERTEX_ARRAY_BINDING);
        int ab=glGetInteger(GL_ARRAY_BUFFER_BINDING),active=glGetInteger(GL_ACTIVE_TEXTURE);
        int func=glGetInteger(GL_DEPTH_FUNC),pbo=glGetInteger(GL_PIXEL_UNPACK_BUFFER_BINDING);
        boolean cull=glIsEnabled(GL_CULL_FACE),test=glIsEnabled(GL_DEPTH_TEST),write=glGetBoolean(GL_DEPTH_WRITEMASK);
        int cullMode=glGetInteger(GL_CULL_FACE_MODE),frontFace=glGetInteger(GL_FRONT_FACE);
        Blending blending=null;
        boolean shadow=scene.mode==Lighting.SHADOW;
        for(int u=maps.length-1;u>=0;u--){
            glActiveTexture(GL_TEXTURE0+u);
            saved[u]=glGetInteger(GL_TEXTURE_BINDING_2D);
            samplers[u]=glGetInteger(GL_SAMPLER_BINDING);
        }
        try {
            glBindBuffer(GL_PIXEL_UNPACK_BUFFER,0);
            for(int u=0;u<maps.length;u++)glBindSampler(u,0);
            if(program==0)upload(rig.pack);
            glDisable(GL_CULL_FACE); glEnable(GL_DEPTH_TEST); glDepthMask(!glass);
            order.prepare(rig,current,glass,vp,shadow);
            if(!vp && scene.mode!=Lighting.SHADOW)glDepthFunc(GL_LESS);
            glUseProgram(program);
            // Inventory and light-space passes must not replace the last displayed pose.
            FloatBuffer matrices=h!=null?h.matrices:scratchMatrices;
            matrices.clear();
            float[] blood=shadow || rig.blood==null?null:rig.blood.stains();
            glUniform1f(loc("spineZ"),rig.spineZ);
            for(int i=0;i<rig.pose.length;i++){
                int at=i*36;
                if(history)matrices.put(at+20,matrices,at,16);
                rig.pose[i].get(at,matrices);
                if(!history)rig.pose[i].get(at+20,matrices);
                matrices.put(at+16,rig.head[i]?1:0);
                matrices.put(at+17,rig.fx!=null && rig.fx.masked[i]?1:0);
                matrices.put(at+18,blood==null || rig.frontZone[i]<0?0:blood[rig.frontZone[i]]);
                matrices.put(at+19,blood==null || rig.backZone[i]<0?0:blood[rig.backZone[i]]);
            }
            glActiveTexture(GL_TEXTURE1);
            glBindTexture(GL_TEXTURE_2D,table);
            glTexSubImage2D(GL_TEXTURE_2D,0,0,0,9,rig.pose.length,GL_RGBA,GL_FLOAT,matrices);
            glActiveTexture(GL_TEXTURE0);
            for(int u=0;u<maps.length;u++)glUniform1i(loc(maps[u]),u);
            glUniform1i(loc("vp"),glass?2:vp?1:0);
            glUniform1f(loc("depth"),depth); glUniform1f(loc("alpha"),alpha);
            glUniform4f(loc("light"),red,green,blue,sky);
            glUniform1i(loc("lightMode"),scene.mode);
            glUniform3f(loc("cameraPos"),scene.eye.x,scene.eye.y,scene.eye.z);
            glUniform4f(loc("keyLight"),scene.direction.x,scene.direction.y,scene.direction.z,scene.key);
            glUniform1i(loc("lampCount"),scene.count);
            Effects fxScene=shadow?null:rig.effects;
            int lamps=fxScene!=null && fxScene.actor.allows(Avatars.LIGHTS)?fxScene.lights:0;
            glUniform1i(loc("fxLights"),lamps);
            if(lamps>0){
                glUniform4fv(loc("fxLamp[0]"),fxScene.lamp);
                glUniform4fv(loc("fxColor[0]"),fxScene.color);
                glUniform4fv(loc("fxAxis[0]"),fxScene.axis);
            }
            if(scene.count>0){
                glUniform4fv(loc("lampPos[0]"),scene.positions);
                glUniform3fv(loc("lampColor[0]"),scene.colors);
            }
            glUniform1i(loc("history"),history?1:0);
            glUniformMatrix4fv(loc("clip"),false,clip.get(uniform));
            glUniformMatrix4fv(loc("plain"),false,plain.get(uniform));
            glUniformMatrix4fv(loc("oldClip"),false,(history?h.previous:current).get(uniform));
            glUniformMatrix4fv(loc("world"),false,world.get(uniform));
            Animation fx=rig.fx;
            int lastMode=-1;
            int faceMode=0;
            // Include mirrored portrait projections. Reversed depth changes the
            // projection determinant without changing the visible face.
            boolean reverse=(current.determinant()>0) ^ ((vp || shadow) && (func==GL_GEQUAL || func==GL_GREATER));
            boolean lastWrite=!glass;
            boolean layers=false;
            for(int pass=0;pass==0 || (pass==1 && layers);pass++){
              boolean overlay=pass==1;
              glUniform1i(loc("overlay"),0);
              for(int index=0;index<order.count;index++){
                var item=order.active[index];
                int layer=vp?depthLayer(item.effective):item.effective.writeDepth()?1:0;
                if(overlay && layer!=2)continue;
                if(vp && !glass && layer==2)layers=true;
                int m=item.mesh,slot=item.slot;
                if(first && rig.headMesh(m))continue;
                var mesh=source.meshes[m];
                var shapes=fx==null?null:fx.graph.morphs[m];
                Geometry g=geometry[m];
                if(g==null)geometry[m]=g=new Geometry(mesh,shapes);
                else glBindVertexArray(g.vao);
                if(first && g.eyeBuffer==null)g.prepareEye(mesh,rig.head);
                int n=first?g.eyeCount[slot]:item.source.indices().remaining()/4;
                if(n==0)continue;
                if(fx!=null)g.apply(mesh,shapes,fx.values);
                {
                    var part=item.effective;
                    int faces=source.v5?part.cull():0;
                    int nextFace=faces==0?0:(mesh.mirrored()!=reverse?-faces:faces);
                    if(nextFace!=faceMode){
                        faceMode=nextFace;
                        if(faces==0)glDisable(GL_CULL_FACE);
                        else{
                            glEnable(GL_CULL_FACE);
                            glFrontFace(nextFace<0?GL_CW:GL_CCW);
                            glCullFace(faces==2?GL_BACK:GL_FRONT);
                        }
                    }
                    if(!vp && !shadow && part.mode()>=Pack.BLEND && part.mode()!=lastMode){
                        if(blending==null)blending=new Blending();
                        blending.over(part.mode()==Pack.ADD);
                    }
                    lastMode=part.mode();
                    boolean targetWrite=!glass && (shadow || part.writeDepth());
                    if(lastWrite!=targetWrite){glDepthMask(targetWrite);lastWrite=targetWrite;}
                    glUniform1i(loc("surface"),source.v5?part.mode():-1);
                    glUniform1i(loc("writeLayer"),layer);
                    glBindBuffer(GL_ELEMENT_ARRAY_BUFFER,first && g.eyeBuffer[slot]!=0?g.eyeBuffer[slot]:g.ebo[slot]);
                    texture(0,part.texture());
                    texture(7,part.adjustmentMask());
                    if(scene.mode!=Lighting.SHADOW)material(part.toon());
                    boolean animated=fx!=null && fx.material[m]!=null;
                    if(animated){
                        property("color",part.color(),fx,m,0);
                        property("tone",part.tone(),fx,m,4);
                        property("st",part.st(),fx,m,15);
                        if(part.toon()!=null)property("emissionColor",part.toon().emission(),fx,m,11);
                        glUniform1f(loc("lightMin"),fx.property(m,8,0));
                        glUniform1f(loc("lightMax"),fx.property(m,9,16));
                        glUniform1f(loc("cutoff"),fx.property(m,10,part.cutoff()));
                    }else{
                        glUniform1f(loc("lightMin"),0);glUniform1f(loc("lightMax"),16);
                        glUniform4fv(loc("color"),part.color());
                        glUniform4fv(loc("tone"),part.tone());
                        glUniform4fv(loc("st"),part.st());
                        glUniform1f(loc("cutoff"),part.cutoff());
                    }
                    if(overlay){
                        // Keep the scene's material tag independent of texture alpha. Only
                        // albedo blends. The closest surface owns normals, light and velocity.
                        if(blending==null)blending=new Blending();
                        blending.coverage(true);
                        glUniform1i(loc("overlay"),1);
                        glDrawElements(GL_TRIANGLES,n,GL_UNSIGNED_INT,0L);
                        glDepthFunc(GL_EQUAL);
                        blending.coverage(false);
                        glUniform1i(loc("overlay"),2);
                        glDrawElements(GL_TRIANGLES,n,GL_UNSIGNED_INT,0L);
                        glDepthFunc(func);
                    }else glDrawElements(GL_TRIANGLES,n,GL_UNSIGNED_INT,0L);
                }
              }
            }
            if(fxScene!=null && fxScene.count>0 && (!vp || glass) && fxScene.actor.allows(Avatars.PARTICLES)){
                if(sprites==null)sprites=new SpritePass();
                if(!vp && blending==null)blending=new Blending();
                sprites.draw(fxScene,clip,world,depth,alpha,scene,vp,blending,first?rig.head:null);
            }
            if(h!=null){
                h.previous.set(current);h.time=now;h.first=first;
            }
        } finally {
            if(blending!=null)blending.restore();
            glBindVertexArray(vao); glBindBuffer(GL_ARRAY_BUFFER,ab);
            glBindBuffer(GL_PIXEL_UNPACK_BUFFER,pbo);
            for(int u=0;u<maps.length;u++){
                glBindSampler(u,samplers[u]);
                glActiveTexture(GL_TEXTURE0+u);glBindTexture(GL_TEXTURE_2D,saved[u]);
            }
            glActiveTexture(active); glUseProgram(prog);
            if(cull)glEnable(GL_CULL_FACE);else glDisable(GL_CULL_FACE);
            glFrontFace(frontFace);glCullFace(cullMode);
            if(!test)glDisable(GL_DEPTH_TEST);
            glDepthFunc(func); glDepthMask(write);
        }
    }
}
