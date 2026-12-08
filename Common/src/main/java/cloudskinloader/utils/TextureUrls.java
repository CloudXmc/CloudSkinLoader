package cloudskinloader.utils;

import java.net.MalformedURLException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** URL组件与内部纹理标记的边界；不重编码服务器已有的签名参数。 */
public final class TextureUrls {
    private TextureUrls() {}
    public static boolean isHttp(String value) {
        return value != null && (value.regionMatches(true,0,"http://",0,7) || value.regionMatches(true,0,"https://",0,8));
    }
    public static String normalizeScheme(String value) {
        int colon=value.indexOf(':');
        return value.substring(0,colon).toLowerCase(Locale.ROOT)+value.substring(colon);
    }
    public static boolean isUsable(String value) {
        if(value==null || value.isBlank()) return false;
        for(String mark:new String[]{"(LOCAL)","(LOCAL_LEGACY)","(BASE64)","(LEGACY)"})
            if(value.startsWith(mark)) return !value.substring(mark.length()).isBlank();
        if(!isHttp(value)) return false;
        try { return !new URL(normalizeScheme(value)).getHost().isEmpty(); }
        catch(MalformedURLException failure) { return false; }
    }
    public static String orNull(String value) { return isUsable(value)?value:null; }
    public static String encodeUsername(String value) {
        StringBuilder out=new StringBuilder();
        for(byte b:value.getBytes(StandardCharsets.UTF_8)) {
            int c=b&255;
            if(c>='a'&&c<='z'||c>='A'&&c<='Z'||c>='0'&&c<='9'||c=='-'||c=='_'||c=='.'||c=='~') out.append((char)c);
            else out.append('%').append("0123456789ABCDEF".charAt(c>>>4)).append("0123456789ABCDEF".charAt(c&15));
        }
        return out.toString();
    }
    public static String usernameFor(String root,String username) {
        return isHttp(root)?encodeUsername(username):username;
    }
}
