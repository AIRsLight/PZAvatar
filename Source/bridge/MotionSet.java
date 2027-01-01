package bridge;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Optional Unity Humanoid samples, bound to the source pack by content and node identity. */
final class MotionSet {
    static final int ACTION=0,STAND=1,WALK=2,RUN=3,SPRINT=4,BACK=5,LEFT=6,RIGHT=7,CROUCH=8,
        SNEAK=9,JUMP=10,FALL=11,LAND=12,RUN_BACK=13,RUN_LEFT=14,RUN_RIGHT=15,PRONE=16;
    static final int BODY=20,COUNT=50,STRIDE=3+COUNT*4;
    static final String[] NAMES={"Pelvis","Spine","Spine1","Spine1","Neck","Head",
        "L_Clavicle","L_UpperArm","L_Forearm","L_Hand","R_Clavicle","R_UpperArm","R_Forearm","R_Hand",
        "L_Thigh","L_Calf","L_Foot","R_Thigh","R_Calf","R_Foot"};
    static final int[] MIRROR={0,1,2,3,4,5,10,11,12,13,6,7,8,9,17,18,19,14,15,16};
    record Clip(String title,boolean loop,boolean mirror,int fingers,int frames,float duration,float[] data){
        boolean strides(){
            // A timeline may contain several identical keyed poses.
            for(int frame=1;frame<frames;frame++)for(int j=14;j<20;j++){
                int k=3+j*4;
                float dot=0;
                for(int h=0;h<4;h++)dot+=data[k+h]*data[frame*STRIDE+k+h];
                if(Math.abs(dot)<.9986f)return true;
            }
            return false;
        }
        void sample(float normalized,Quaternionf[] output,Vector3f hips,Quaternionf temp){
            float t=(frames-1)*(loop?normalized-(float)Math.floor(normalized):Math.min(1,Math.max(0,normalized)));
            int lo=Math.max(0,Math.min((int)t,frames-1));
            int a=lo*STRIDE,b=Math.min(lo+1,frames-1)*STRIDE;
            t-=lo;
            hips.set(mix(a,b,t)*(mirror?-1:1),mix(a+1,b+1,t),mix(a+2,b+2,t));
            for(int i=0;i<COUNT;i++){
                int j=!mirror?i:i<BODY?MIRROR[i]:i<35?i+15:i-15;
                int k=3+j*4;
                var q=read(output[i],a+k);
                if(t>0)q.slerp(read(temp,b+k),t);
                if(mirror){q.y=-q.y;q.z=-q.z;}
            }
        }
        private float mix(int a,int b,float f){return data[a]+f*(data[b]-data[a]);}
        private Quaternionf read(Quaternionf q,int k){return q.set(data[k],data[k+1],data[k+2],data[k+3]);}
    }
    final int[] map=new int[COUNT],parents=new int[COUNT],fingers=new int[30];
    // PRONE is a runtime fallback. Authored prone poses stay in the PZM2 controller graph.
    final Clip[] base=new Clip[PRONE+1];
    final List<Clip> samples=new ArrayList<>();
    final int[] emote=new int[17];
    final boolean[] striding,prone;
    static final class Program {
        public FxGraph.Parameter[] parameters;
        public FxGraph.Channel[] channels;
        public FxGraph.Clip[] clips;
        public FxGraph.Layer[] layers;
        public int[] samples,origins,emotes;
    }
    static MotionSet read(Pack pack,Path file,String key)throws Exception{
        if(!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS))return null;
        long len=Files.size(file);
        require(len>=240 && len<=27L*1024*1024);
        byte[] bytes=Files.readAllBytes(file);
        return new MotionSet(pack,ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN),key);
    }
    static void require(boolean valid)throws IOException{
        if(!valid)throw new IOException("Invalid or mismatched PZM2 motion file");
    }
    private MotionSet(Pack pack,ByteBuffer in,String key)throws IOException{
        require(in.getInt()==0x324d5a50);
        byte[] hash=new byte[32];in.get(hash);
        require(key.equals(HexFormat.of().formatHex(hash)));
        int[] mapped=new int[pack.nodes.length];
        Arrays.fill(mapped,-1);
        for(int i=0;i<COUNT;i++){
            int node=map[i]=in.getInt();
            require(node>=-1 && node<pack.nodes.length);
            if(i<BODY && i!=2 && i!=3 && i!=4 && i!=6 && i!=10)require(node>=0);
            if(node<0)continue;
            require(mapped[node]==-1);
            var n=pack.nodes[node];
            if(i<BODY)require(n.driver().equals("Bip01_"+NAMES[i]));
            else require(n.driver().isEmpty());
            mapped[node]=i;
        }
        for(int i=0;i<COUNT;i++){
            int node=map[i];
            if(node<0){parents[i]=-1;continue;}
            int parent=pack.nodes[node].parent();
            while(parent>=0 && mapped[parent]<0)parent=pack.nodes[parent].parent();
            parents[i]=parent<0?-1:mapped[parent];
            require(parents[i]<i);
            if(i>=BODY)require(parents[i]==(i<35?9:13) || parents[i]>=i-(i-BODY)%3);
        }
        System.arraycopy(map,BODY,fingers,0,30);
        int graphSize=in.getInt();
        require(graphSize>0 && graphSize<=8*1024*1024 && graphSize<=in.remaining());
        byte[] json=new byte[graphSize];in.get(json);
        Program program=new com.fasterxml.jackson.databind.ObjectMapper().readValue(json,Program.class);
        int n=in.getInt(),total=0,actions=0;
        require(n>=0 && n<=175);
        for(int i=0;i<n;i++){
            int slot=in.get()&255;
            require(slot<PRONE && (slot==ACTION?++actions<=160:base[slot]==null));
            int length=in.getInt();
            require(length>=1 && length<=256);
            byte[] title=new byte[length];in.get(title);
            String label=new String(title,StandardCharsets.UTF_8).replaceAll("[\\p{Cntrl}<>]","").trim();
            int loop=in.get()&255,mirror=in.get()&255,hands=in.get()&255;
            require(loop<=1 && mirror<=1 && hands<=3);
            int frames=in.getInt();
            require(frames>=1 && frames<=5402 && (total+=frames)<=22000);
            float seconds=in.getFloat();
            require(frames==1?seconds==0:seconds>.001f && seconds<=1800);
            require(in.remaining()>=STRIDE*frames*Float.BYTES);
            float[] data=new float[STRIDE*frames];
            in.asFloatBuffer().get(data);
            in.position(in.position()+data.length*4);
            for(int k=0;k<data.length;k+=STRIDE){
                for(int j=0;j<3;j++)require(Math.abs(data[k+j])<=2);
                for(int j=k+3;j<k+STRIDE;j+=4){
                    float sq=0;
                    for(int h=0;h<4;h++)sq+=data[j+h]*data[j+h];
                    require(sq>.995f && sq<1.005f);
                }
            }
            if(mirror==1)hands=((hands&1)<<1)|(hands>>1);
            var clip=new Clip(label,loop==1,mirror==1,hands,frames,seconds,data);
            samples.add(clip);
            if(slot!=ACTION)base[slot]=clip;
        }
        require(!in.hasRemaining());
        FxGraph merged=MotionLink.connect(pack,this,program);
        var defaults=new DefaultEmotes(pack,this);
        defaults.complete();
        striding=new boolean[samples.size()+1];
        prone=new boolean[striding.length];
        for(int i=0;i<samples.size();i++){
            striding[i+1]=samples.get(i).strides();
            prone[i+1]=defaults.lowPose(samples.get(i));
        }
        for(int slot=WALK;slot<base.length;slot++)
            if(movingSlot(slot) && base[slot]!=null && !base[slot].strides())base[slot]=null;
        pack.fx=merged;
    }
    static boolean movingSlot(int slot){
        return slot>=WALK && slot<=RIGHT || slot==SNEAK || slot>=RUN_BACK && slot<=RUN_RIGHT;
    }
}
