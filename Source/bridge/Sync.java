package bridge;

import java.util.HexFormat;

final class Sync {
    static final int MAX_BITS=256;
    private static int emote(Avatars.Actor a){
        return a.fx==null?-1:a.fx.graph.byName.getOrDefault("VRCEmote",-1);
    }
    static boolean room(Avatars.Actor a){
        return a.motion.set!=null && a.fx!=null && a.fx.graph.bits<MAX_BITS;
    }
    static boolean emoteRoom(Avatars.Actor a,int i){
        return room(a) && i>=0 && !a.fx.graph.parameters[i].expression && a.fx.graph.bits+9<=MAX_BITS;
    }
    private static int extension(Avatars.Actor a){
        if(!room(a))return 0;
        int i=emote(a);
        if(emoteRoom(a,i) && a.fx.read(i)>0)return 9;
        return a.motion.enabled?1:0;
    }
    static int bits(Avatars.Actor a){
        return (a.fx==null?0:a.fx.graph.bits)+extension(a);
    }
    static String state(Avatars.Actor a){
        String core=a.fx==null?"-":a.fx.graph.schema;
        String wire=encode(a.fx);
        int extra=extension(a);
        if(extra==0)return a.asset.key+":"+core+":"+wire;
        int used=a.fx.graph.bits;
        byte[] bytes=new byte[(used+extra+7)/8];
        if(!wire.equals("-")){
            byte[] data=HexFormat.of().parseHex(wire);
            System.arraycopy(data,0,bytes,0,data.length);
        }
        int payload=(a.motion.enabled?1:0)|(extra==9?Math.round(a.fx.read(emote(a)))<<1:0);
        for(int j=0;j<extra;j++)bytes[(used+j)>>3]|=((payload>>j)&1)<<((used+j)&7);
        return a.asset.key+":"+(core.equals("-")?"":core)+(extra==1?"b":"bi")+":"+HexFormat.of().formatHex(bytes);
    }
    static boolean receive(Avatars.Actor a,String schema,String wire,long now){
        String core=a.fx==null?"-":a.fx.graph.schema;
        String prefix=core.equals("-")?"":core;
        int extra=schema.equals(core)?0:schema.equals(prefix+"b")?1:schema.equals(prefix+"bi")?9:-1;
        if(extra<0 || !valid(a.asset.key,schema,wire))return false;
        int i=emote(a);
        boolean synthetic=i>=0 && !a.fx.graph.parameters[i].expression;
        if(extra==9 && a.motion.set!=null && !synthetic)return false;
        int used=a.fx==null?0:a.fx.graph.bits;
        int payload=0;
        if(extra!=0){
            var data=HexFormat.of().parseHex(wire);
            for(int j=0;j<extra;j++)payload|=((data[(used+j)>>3]>>((used+j)&7))&1)<<j;
            int n=(used+7)/8;
            if(used%8!=0)data[n-1]&=(1<<(used%8))-1;
            wire=n==0?"-":HexFormat.of().formatHex(data,0,n);
        }
        if(!apply(a.fx,wire))return false;
        a.motion.enabled=a.motion.set!=null && (payload&1)!=0;
        if(synthetic)a.fx.set(i,payload>>>1,false);
        return true;
    }
    private Sync(){}
    static boolean valid(String key,String schema,String data){
        if(key==null || schema==null || data==null)return false;
        if("none".equals(key))return "-".equals(schema) && "-".equals(data);
        if(key.length()!=64 || !key.matches("[0-9a-f]{64}"))return false;
        if(schema.equals("-"))return data.equals("-");
        if(schema.isEmpty() || schema.length()>MAX_BITS || data.length()>64)return false;
        int bits=0;
        for(int i=0;i<schema.length();i++){
            bits+=switch(schema.charAt(i)){case 'b' -> 1;case 'i','f' -> 8;default -> MAX_BITS+1;};
            if(bits>MAX_BITS)return false;
        }
        if(data.length()!=2*((bits+7)/8) || !data.matches("[0-9a-f]+"))return false;
        byte[] bytes=HexFormat.of().parseHex(data);
        if(bits%8!=0 && ((bytes[bytes.length-1]&255)>>(bits%8))!=0)return false;
        for(int i=0,bit=0;i<schema.length();i++){
            char type=schema.charAt(i);
            if(type=='f'){
                int index=bit/8;
                int v=(bytes[index]&255)|(index+1<bytes.length?(bytes[index+1]&255)<<8:0);
                if(((v>>(bit%8))&255)==128)return false;
            }
            bit+=type=='b'?1:8;
        }
        return true;
    }
    static String encode(Animation a){
        if(a==null || a.graph.bits==0)return "-";
        if(a.graph.bits>MAX_BITS)throw new IllegalArgumentException("VRC sync budget exceeded");
        byte[] bytes=new byte[(a.graph.bits+7)/8];
        int offset=0;
        for(int i:a.graph.network){
            int type=a.graph.parameters[i].type;
            int v=Builtins.is(a.graph.parameters[i].name)?0:Math.round(a.parameters[i]*(type==2?127:1));
            int bits=type==0?1:8;
            for(int j=0;j<bits;j++,offset++)bytes[offset>>3]|=((v>>j)&1)<<(offset&7);
        }
        return HexFormat.of().formatHex(bytes);
    }
    static boolean apply(Animation a,String wire){
        if(wire==null)return false;
        if(a==null || a.graph.bits==0)return "-".equals(wire);
        if(a.local || a.graph.bits>MAX_BITS || wire.length()!=2*((a.graph.bits+7)/8))return false;
        byte[] data;
        try{data=HexFormat.of().parseHex(wire);}catch(IllegalArgumentException e){return false;}
        int offset=0;
        float[] decoded=new float[a.graph.network.length];
        for(int n=0;n<decoded.length;n++){
            int i=a.graph.network[n];
            int type=a.graph.parameters[i].type;
            int bits=type==0?1:8,v=0;
            for(int j=0;j<bits;j++,offset++)v|=((data[offset>>3]>>(offset&7))&1)<<j;
            if(type==2 && v==128)return false;
            decoded[n]=type==2?(byte)v/127f:v;
        }
        if(offset%8!=0 && ((data[data.length-1]&255)>>(offset%8))!=0)return false;
        for(int n=0;n<decoded.length;n++)a.set(a.graph.network[n],decoded[n],true);
        return true;
    }
}
