package bridge;

import java.util.Arrays;
import zombie.characters.IsoPlayer;
import zombie.characterTextures.BloodBodyPartType;
import zombie.core.skinnedmodel.visual.HumanVisual;
import zombie.core.skinnedmodel.visual.ItemVisuals;
import static zombie.characterTextures.BloodBodyPartType.*;

/** Per-player PZ appearance. Only immutable snapshots cross to the render thread. */
final class Blood {
    private static final BloodBodyPartType[] PARTS=BloodBodyPartType.values();
    private static final float[] CLEAN=new float[MAX.index()];
    private final float[] sample=new float[CLEAN.length];
    private final ItemVisuals clothes=new ItemVisuals();
    private long next;
    private boolean warned;
    private volatile float[] current=CLEAN;

    void tick(IsoPlayer player,long now){
        if(now<next)return;
        next=now+100_000_000L;
        if(player==null){current=CLEAN;return;}
        try{
            player.getItemVisuals(clothes);
            read(player.getHumanVisual(),clothes);
        }catch(RuntimeException ex){
            current=CLEAN;
            if(!warned){warned=true;System.err.println("[PZA] Blood unavailable: "+ex);}
        }finally{clothes.clear();}
    }

    void read(HumanVisual skin,ItemVisuals worn){
        boolean any=false;
        // Avatar outfits need not correspond to PZ clothing layers. Use the
        // strongest stain at each location without stacking overlapping garments.
        for(var part:PARTS){
            if(part==MAX)continue;
            float level=skin==null?0:skin.getBlood(part);
            for(int i=0;i<worn.size() && level<1;i++){
                var item=worn.get(i);
                if(item!=null)level=Math.max(level,item.getBlood(part));
            }
            sample[part.index()]=level;
            any|=level>0;
        }
        if(!any)current=CLEAN;
        else if(!Arrays.equals(current,sample))current=sample.clone();
    }
    float[] stains(){return current==CLEAN?null:current;}

    static int region(String bone,int inherited){
        return switch(bone){
            case "Bip01_L_Hand","Bip01_L_Finger1" -> Hand_L.index();
            case "Bip01_R_Hand","Bip01_R_Finger1" -> Hand_R.index();
            case "Bip01_L_Forearm" -> ForeArm_L.index();
            case "Bip01_R_Forearm" -> ForeArm_R.index();
            case "Bip01_L_UpperArm" -> UpperArm_L.index();
            case "Bip01_R_UpperArm" -> UpperArm_R.index();
            case "Bip01_L_Clavicle","Bip01_R_Clavicle","Bip01_Spine1" -> Torso_Upper.index();
            case "Bip01_Spine" -> Torso_Lower.index();
            case "Bip01_Pelvis" -> Groin.index();
            case "Bip01_Neck" -> Neck.index();
            case "Bip01_Head" -> Head.index();
            case "Bip01_L_Thigh" -> UpperLeg_L.index();
            case "Bip01_R_Thigh" -> UpperLeg_R.index();
            case "Bip01_L_Calf" -> LowerLeg_L.index();
            case "Bip01_R_Calf" -> LowerLeg_R.index();
            case "Bip01_L_Foot" -> Foot_L.index();
            case "Bip01_R_Foot" -> Foot_R.index();
            default -> inherited;
        };
    }
    static int rear(int front){
        return front==Torso_Upper.index() || front==Torso_Lower.index()?Back.index():front;
    }
}
