package cloudskinloader.profile;

import org.apache.commons.lang3.StringUtils;
import cloudskinloader.utils.TextureUrls;

/**The instance to storage user's profile in memory temporarily.
 * In this manner, it could be easier to pass profile in program.
 * @since 13.1
 */
public class UserProfile {

    public final static UserProfile NULL = new UserProfile();
    
    /**
     * Direct url for skin.
     * @since 13.1
     */
    public String skinUrl=null;
    
    /**
     * Model for skin.
     * default/slim
     * @since 13.1
     */
    public String model=null;
    
    /**
     * Direct url for cape.
     * @since 13.1
     */
    public String capeUrl=null;
    
    /**
     * Direct url for elytra.
     * @since 14.5
     */
    public String elytraUrl=null;
    
    public void put(ModelManager0.Model model,String url){
        if(model==null||!TextureUrls.isUsable(url))
            return;
        switch(model){
        case SKIN_DEFAULT:
            this.skinUrl=url;
            this.model="default";
            return;
        case SKIN_SLIM:
            this.skinUrl=url;
            this.model="slim";
            return;
        case CAPE:
            this.capeUrl=url;
            return;
        case ELYTRA:
            this.elytraUrl = url;
        }
    }
    
    /**
     * Get parsed String to output the instance.
     */
    @Override
    public String toString(){
        return toString(0);
    }
    public String toString(long expiry){
        return "(SkinUrl: "+skinUrl+
                " , Model: "+model+
                " , CapeUrl: "+capeUrl+
                (StringUtils.isBlank(elytraUrl)?" ":" , ElytraUrl: "+elytraUrl)+
                (expiry==0?"":(" , Expiry: "+expiry))+")";
    }
    
    /**
     * Check if the instance is empty.
     * @return status (true - empty)
     */
    public boolean isEmpty(){
        return !TextureUrls.isUsable(skinUrl) && !TextureUrls.isUsable(capeUrl) && !TextureUrls.isUsable(elytraUrl);
    }
    /**
     * Check if the instance is full(Both skin and cape).
     * @return status (true - full)
     * @since 14.7
     */
    public boolean isFull(){
        return TextureUrls.isUsable(skinUrl) && TextureUrls.isUsable(capeUrl);
    }
    public boolean hasSkinUrl(){
        return TextureUrls.isUsable(skinUrl);
    }
    public void mix(UserProfile profile){
        if(profile==null)
            return;
        if(!TextureUrls.isUsable(this.skinUrl) && TextureUrls.isUsable(profile.skinUrl)) {
            this.skinUrl = profile.skinUrl;
            this.model = profile.model;
        }
        if(!TextureUrls.isUsable(this.capeUrl) && TextureUrls.isUsable(profile.capeUrl))
            this.capeUrl=profile.capeUrl;
        if(!TextureUrls.isUsable(this.elytraUrl) && TextureUrls.isUsable(profile.elytraUrl))
            this.elytraUrl=profile.elytraUrl;
    }
}
