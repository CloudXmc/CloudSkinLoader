package cloudskinloader.loader;

import com.google.common.base.Ticker;
import com.google.common.cache.Cache;
import java.lang.reflect.Method;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.Test;
import static org.junit.Assert.*;

public class MojangProfileCacheFixTest {
    @SuppressWarnings("unchecked")
    private Cache<String,MojangAPILoader.MinecraftProfilePropertiesResponse> cache(AtomicLong clock) throws Exception {
        Method factory=MojangAPILoader.class.getDeclaredMethod("createGameProfileCache",Ticker.class);
        factory.setAccessible(true);
        return (Cache<String,MojangAPILoader.MinecraftProfilePropertiesResponse>)factory.invoke(null,new Ticker(){public long read(){return clock.get();}});
    }
    @Test public void namesExpireEvenWhenTheyAreReadFrequently() throws Exception {
        AtomicLong clock=new AtomicLong();var cache=cache(clock);
        var first=new MojangAPILoader.MinecraftProfilePropertiesResponse();cache.put("origin player",first);
        clock.set(TimeUnit.MINUTES.toNanos(9));assertSame(first,cache.getIfPresent("origin player"));
        clock.set(TimeUnit.MINUTES.toNanos(10)+1);assertNull(cache.getIfPresent("origin player"));
        var second=new MojangAPILoader.MinecraftProfilePropertiesResponse();cache.put("origin player",second);
        assertSame(second,cache.getIfPresent("origin player"));
    }
    @Test public void distinctNamesHaveAFiniteRetentionLimit() throws Exception {
        var cache=cache(new AtomicLong());
        for(int i=0;i<6000;i++)cache.put("origin "+i,new MojangAPILoader.MinecraftProfilePropertiesResponse());
        cache.cleanUp();assertTrue(cache.size()<=4096);assertNotNull(cache.getIfPresent("origin 5999"));
    }
}
