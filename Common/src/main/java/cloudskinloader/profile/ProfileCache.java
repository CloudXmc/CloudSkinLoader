package cloudskinloader.profile;

import java.io.File;
import java.util.Deque;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import cloudskinloader.CustomSkinLoader;
import cloudskinloader.utils.TimeUtil;
import org.apache.commons.io.FileUtils;

public class ProfileCache {
    public static File PROFILE_CACHE_DIR = new File(CustomSkinLoader.DATA_DIR, "ProfileCache");
    private static final int MAXIMUM_ENTRIES = 4096;
    private static final long IDLE_EXPIRY_NANOS = TimeUnit.MINUTES.toNanos(30);

    // 已完成结果有界；在途任务单独持有，不能因 LRU 淘汰又启动相同任务。
    private final Map<String, CachedProfile> cachedProfiles = new LinkedHashMap<>(16, 0.75F, true);
    private final Map<String, CachedProfile> localProfiles = new LinkedHashMap<>(16, 0.75F, true);
    private final Map<String, CompletableFuture<UserProfile>> inFlight = new ConcurrentHashMap<>();
    private final Map<String, Deque<Function<UserProfile, ?>>> profileLoaders = new ConcurrentHashMap<>();
    private final int maximumEntries;
    private final long idleExpiryNanos;
    private final LongSupplier monotonicClock;

    public ProfileCache() {
        this(MAXIMUM_ENTRIES, IDLE_EXPIRY_NANOS, System::nanoTime);
    }

    @SuppressWarnings("ResultOfMethodCallIgnored")
    ProfileCache(int maximumEntries, long idleExpiryNanos, LongSupplier monotonicClock) {
        if (maximumEntries < 1 || idleExpiryNanos < 1) throw new IllegalArgumentException("Invalid cache limits");
        this.maximumEntries = maximumEntries;
        this.idleExpiryNanos = idleExpiryNanos;
        this.monotonicClock = monotonicClock;
        if (!PROFILE_CACHE_DIR.exists()) PROFILE_CACHE_DIR.mkdir();
    }

    public synchronized boolean isExist(String username) {
        return findProfile(username) != null;
    }

    public synchronized boolean isLoading(String username) {
        String key = normalize(username);
        CachedProfile profile = findProfile(key);
        return isInFlight(key) || profile != null && profile.loading;
    }

    public synchronized boolean isReady(String username) {
        CachedProfile profile = findProfile(username);
        return profile != null && profile.expiryTime > TimeUtil.getCurrentUnixTimestamp();
    }

    public synchronized boolean isExpired(String username) {
        String key = normalize(username);
        CachedProfile profile = findProfile(key);
        boolean expired = profile == null || profile.expiryTime <= TimeUtil.getCurrentUnixTimestamp();
        if (expired && profile != null && !profile.loading && !isInFlight(key)) cachedProfiles.remove(key);
        return expired;
    }

    public synchronized UserProfile getProfile(String username) {
        CachedProfile profile = findProfile(username);
        return profile == null ? null : profile.profile;
    }

    public synchronized UserProfile getReadyProfile(String username) {
        CachedProfile profile = findProfile(username);
        return profile != null && profile.expiryTime > TimeUtil.getCurrentUnixTimestamp() ? profile.profile : null;
    }

    public synchronized long getExpiry(String username) {
        CachedProfile profile = findProfile(username);
        return profile == null ? 0 : profile.expiryTime;
    }

    public UserProfile getLocalProfile(String username) {
        String key = normalize(username);
        synchronized (this) {
            prune(localProfiles);
            CachedProfile profile = localProfiles.get(key);
            if (profile != null) {
                profile.lastAccessNanos = monotonicClock.getAsLong();
                return profile.profile;
            }
        }
        return loadLocalProfile(username);
    }

    public Function<UserProfile, ?> getLastLoader(String username) {
        Deque<Function<UserProfile, ?>> deque = profileLoaders.get(username);
        return deque == null ? null : deque.pollLast();
    }

    /** Atomically shares one query; cancelling a caller's dependent future cannot cancel the owner. */
    public CompletableFuture<UserProfile> loadProfile(String username, boolean isSkull, Supplier<UserProfile> loader, Executor executor) {
        String key = normalize(username);
        // 非默认配置的 skull 分支要求继续寻找 skin，不能与提前接受 cape 的查询混淆。
        String mode = CustomSkinLoader.config.forceLoadAllTextures ? "all:" : isSkull ? "skull:" : "profile:";
        String flightKey = mode + key;
        CompletableFuture<UserProfile> owner = new CompletableFuture<>();
        CompletableFuture<UserProfile> existing = inFlight.putIfAbsent(flightKey, owner);
        if (existing != null) return existing.thenApply(profile -> profile);
        try {
            executor.execute(() -> {
                try {
                    owner.complete(loader.get());
                } catch (Throwable failure) {
                    owner.completeExceptionally(failure);
                } finally {
                    inFlight.remove(flightKey, owner);
                    synchronized (ProfileCache.this) { prune(cachedProfiles); }
                }
            });
        } catch (RuntimeException | Error failure) {
            inFlight.remove(flightKey, owner);
            owner.completeExceptionally(failure);
        }
        return owner.thenApply(profile -> profile);
    }

    public synchronized void setLoading(String username, boolean loading) {
        String key = normalize(username);
        CachedProfile profile = findProfile(key);
        if (profile == null && !loading) return;
        if (profile == null) {
            profile = new CachedProfile();
            cachedProfiles.put(key, profile);
        }
        profile.loading = loading;
        profile.lastAccessNanos = monotonicClock.getAsLong();
        if (!loading && profile.profile == null) cachedProfiles.remove(key);
        prune(cachedProfiles);
    }

    public void updateCache(String username, UserProfile profile) {
        updateCache(username, profile, CustomSkinLoader.config.enableLocalProfileCache);
    }

    public void updateCache(String username, UserProfile profile, boolean saveLocalProfile) {
        String key = normalize(username);
        synchronized (this) {
            CachedProfile cached = cachedProfiles.computeIfAbsent(key, ignored -> new CachedProfile());
            cached.profile = profile;
            cached.expiryTime = TimeUtil.getUnixTimestamp(CustomSkinLoader.config.cacheExpiry);
            cached.lastAccessNanos = monotonicClock.getAsLong();
            prune(cachedProfiles);
        }
        if (saveLocalProfile) saveLocalProfile(username, profile);
    }

    private CachedProfile findProfile(String username) {
        prune(cachedProfiles);
        CachedProfile profile = cachedProfiles.get(normalize(username));
        if (profile != null) profile.lastAccessNanos = monotonicClock.getAsLong();
        return profile;
    }

    private boolean isInFlight(String key) {
        return inFlight.containsKey("all:" + key) || inFlight.containsKey("profile:" + key) || inFlight.containsKey("skull:" + key);
    }

    private void prune(Map<String, CachedProfile> profiles) {
        long now = monotonicClock.getAsLong();
        Iterator<Map.Entry<String, CachedProfile>> iterator = profiles.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<String, CachedProfile> entry = iterator.next();
            CachedProfile profile = entry.getValue();
            boolean idle = now - profile.lastAccessNanos >= idleExpiryNanos;
            if (!idle && profiles.size() <= maximumEntries) break;
            if (!profile.loading && !isInFlight(entry.getKey())) iterator.remove();
        }
    }

    private static String normalize(String username) {
        return username.toLowerCase(Locale.ROOT);
    }

    private UserProfile loadLocalProfile(String username) {
        UserProfile profile = UserProfile.NULL;
        File localProfile = new File(PROFILE_CACHE_DIR, normalize(username) + ".json");
        if (localProfile.isFile()) {
            try {
                String json = FileUtils.readFileToString(localProfile, "UTF-8");
                UserProfile loaded = CustomSkinLoader.GSON.fromJson(json, UserProfile.class);
                if (loaded != null) profile = loaded;
                CustomSkinLoader.logger.info("Successfully load LocalProfile.");
            } catch (Exception e) {
                CustomSkinLoader.logger.info("Failed to load LocalProfile.(" + e + ")");
            }
        }
        synchronized (this) {
            CachedProfile cached = new CachedProfile();
            cached.profile = profile;
            cached.lastAccessNanos = monotonicClock.getAsLong();
            localProfiles.put(normalize(username), cached);
            prune(localProfiles);
        }
        return profile;
    }

    @SuppressWarnings("ResultOfMethodCallIgnored")
    private void saveLocalProfile(String username, UserProfile profile) {
        String json = CustomSkinLoader.GSON.toJson(profile);
        File localProfile = new File(PROFILE_CACHE_DIR, username + ".json");
        if (localProfile.exists()) localProfile.delete();
        try {
            FileUtils.write(localProfile, json, "UTF-8");
            CustomSkinLoader.logger.info("Successfully save LocalProfile.");
        } catch (Exception e) {
            CustomSkinLoader.logger.info("Failed to save LocalProfile.(" + e + ")");
        }
    }
}

class CachedProfile {
    public UserProfile profile;
    public long expiryTime;
    public long lastAccessNanos;
    public boolean loading;
}
