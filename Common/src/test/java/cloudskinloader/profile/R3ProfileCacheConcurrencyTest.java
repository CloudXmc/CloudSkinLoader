package cloudskinloader.profile;

import com.mojang.authlib.GameProfile;
import cloudskinloader.CustomSkinLoader;
import cloudskinloader.config.SkinSiteProfile;
import cloudskinloader.loader.ProfileLoader;
import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.ArrayList;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import static org.junit.Assert.*;

/** Regression tests for r3 review 01/02; all profile sources are memory-only. */
public class R3ProfileCacheConcurrencyTest {
    private Map<String, ProfileLoader.IProfileLoader> originalLoaders;

    @Before public void isolateLoaders() {
        assertNotNull(CustomSkinLoader.config);
        originalLoaders = new HashMap<>(ProfileLoader.LOADERS);
    }

    @After public void restoreLoaders() {
        ProfileLoader.LOADERS.clear();
        ProfileLoader.LOADERS.putAll(originalLoaders);
    }

    @Test public void loadingDoesNotPretendThatAnEmptyCacheIsReady() {
        ProfileCache cache = new ProfileCache();
        cache.setLoading("pending", true);
        try {
            assertTrue(cache.isLoading("pending"));
            assertFalse("An in-flight query is not a completed cache hit", cache.isReady("pending"));
        } finally { cache.setLoading("pending", false); }
    }

    @Test public void readMissesDoNotAllocateCacheEntries() throws Exception {
        ProfileCache cache = new ProfileCache();
        for (int i = 0; i < 100; i++) {
            assertNull(cache.getProfile("missing-" + i));
            assertEquals(0, cache.getExpiry("missing-" + i));
            cache.setLoading("missing-" + i, false);
        }
        assertEquals("Read-only misses must not retain empty records", 0, entries(cache).size());
    }

    @Test public void expiredCheckReleasesAnInactiveEntry() throws Exception {
        ProfileCache cache = new ProfileCache();
        cache.updateCache("expired", profile("one"), false);
        Object record = entries(cache).get("expired");
        Field expiry = record.getClass().getDeclaredField("expiryTime");
        expiry.setAccessible(true); expiry.setLong(record, 1L);
        assertTrue(cache.isExpired("expired"));
        assertFalse("An inactive expired record should not remain strongly reachable", entries(cache).containsKey("expired"));
    }

    @Test public void completedProfileCacheHasAFiniteCapacity() throws Exception {
        ProfileCache cache = new ProfileCache();
        for (int i = 0; i < 5000; i++) cache.updateCache("capacity-" + i, profile(Integer.toString(i)), false);
        assertTrue("Completed cache must be bounded to 4096 records", entries(cache).size() <= 4096);
        assertNotNull("Most recent record should survive eviction", cache.getProfile("capacity-4999"));
    }

    @Test public void sameProfileSharesOneInFlightSourceBatch() throws Exception {
        int sources = CustomSkinLoader.config.loadlist.size();
        AtomicInteger calls = new AtomicInteger();
        CountDownLatch firstBatch = new CountDownLatch(sources);
        CountDownLatch duplicateBatch = new CountDownLatch(sources * 2);
        CountDownLatch release = new CountDownLatch(1);
        replaceLoaders((site, user) -> {
            calls.incrementAndGet(); firstBatch.countDown(); duplicateBatch.countDown();
            if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("test release timed out");
            return profile("shared");
        });
        GameProfile user = new GameProfile(UUID.randomUUID(), "R3Shared");
        try (ExecutorService callers = Executors.newFixedThreadPool(2)) {
            Future<UserProfile> first = callers.submit(() -> CustomSkinLoader.loadProfile(user));
            assertTrue("First source batch should start", firstBatch.await(3, TimeUnit.SECONDS));
            CountDownLatch secondEntered = new CountDownLatch(1);
            Future<UserProfile> second = callers.submit(() -> { secondEntered.countDown(); return CustomSkinLoader.loadProfile(user); });
            assertTrue(secondEntered.await(3, TimeUnit.SECONDS));
            boolean duplicate = duplicateBatch.await(250, TimeUnit.MILLISECONDS);
            release.countDown();
            UserProfile a = first.get(3, TimeUnit.SECONDS), b = second.get(3, TimeUnit.SECONDS);
            assertFalse("Second caller must share the in-flight result", duplicate);
            assertEquals("Exactly one fixed source batch is expected", sources, calls.get());
            assertEquals(a.skinUrl, b.skinUrl);
        } finally { release.countDown(); }
    }

    @Test public void noResultDoesNotLeaveLoadingStateAndCanRetry() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        replaceLoaders((site, user) -> { calls.incrementAndGet(); return null; });
        GameProfile user = new GameProfile(UUID.randomUUID(), "R3Retry");
        assertTrue(CustomSkinLoader.loadProfile(user).isEmpty());
        int initial = calls.get();
        assertEquals(CustomSkinLoader.config.loadlist.size(), initial);
        assertTrue(CustomSkinLoader.loadProfile(user).isEmpty());
        assertEquals(initial * 2, calls.get());
        Field field = CustomSkinLoader.class.getDeclaredField("profileCache"); field.setAccessible(true);
        ProfileCache cache = (ProfileCache) field.get(null);
        assertFalse(cache.isLoading(user.toString()));
    }

    @Test public void invalidUsernameStillRestoresCallerThreadName() {
        String before = Thread.currentThread().getName();
        CustomSkinLoader.loadProfile(new GameProfile(UUID.randomUUID(), " "));
        assertEquals(before, Thread.currentThread().getName());
    }

    @Test public void idleEntriesExpireWithoutWaitingForWallClock() {
        AtomicLong clock = new AtomicLong();
        ProfileCache cache = new ProfileCache(3, 100, clock::get);
        cache.updateCache("old", profile("old"), false);
        clock.set(50);
        cache.updateCache("recent", profile("recent"), false);
        clock.set(110);
        assertTrue(cache.isExist("recent"));
        assertFalse(cache.isExist("old"));
    }

    @Test public void evictionKeepsRecentlyReadEntries() {
        ProfileCache cache = new ProfileCache(2, TimeUnit.MINUTES.toNanos(1), System::nanoTime);
        cache.updateCache("first", profile("first"), false);
        cache.updateCache("second", profile("second"), false);
        assertNotNull(cache.getProfile("first"));
        cache.updateCache("third", profile("third"), false);
        assertNotNull(cache.getProfile("first"));
        assertNull(cache.getProfile("second"));
        assertNotNull(cache.getProfile("third"));
    }

    @Test public void cancellationOfOneWaiterDoesNotCancelSharedWork() {
        ProfileCache cache = new ProfileCache();
        ArrayDeque<Runnable> queue = new ArrayDeque<>();
        AtomicInteger calls = new AtomicInteger();
        CompletableFuture<UserProfile> owner = cache.loadProfile("cancel", false, () -> { calls.incrementAndGet(); return profile("owner"); }, queue::add);
        CompletableFuture<UserProfile> waiter = cache.loadProfile("cancel", false, () -> { throw new AssertionError("duplicate query"); }, queue::add);
        assertTrue(waiter.cancel(true));
        assertFalse(owner.isDone());
        queue.remove().run();
        assertEquals("https://memory.invalid/owner", owner.join().skinUrl);
        assertEquals(1, calls.get());
        assertFalse(cache.isLoading("cancel"));
    }

    @Test public void exceptionalQueryCanBeRetried() {
        ProfileCache cache = new ProfileCache();
        CompletableFuture<UserProfile> failed = cache.loadProfile("exception", false, () -> { throw new IllegalStateException("expected test failure"); }, Runnable::run);
        try { failed.join(); fail("Expected exception"); } catch (CompletionException expected) { assertTrue(expected.getCause() instanceof IllegalStateException); }
        assertFalse(cache.isLoading("exception"));
        UserProfile retry = cache.loadProfile("exception", false, () -> profile("retry"), Runnable::run).join();
        assertEquals("https://memory.invalid/retry", retry.skinUrl);
    }

    @Test public void executorRejectionReleasesClaim() {
        ProfileCache cache = new ProfileCache();
        CompletableFuture<UserProfile> failed = cache.loadProfile("rejected", false, () -> profile("unused"), task -> { throw new RejectedExecutionException("expected rejection"); });
        try { failed.join(); fail("Expected rejection"); } catch (CompletionException expected) { assertTrue(expected.getCause() instanceof RejectedExecutionException); }
        assertFalse(cache.isLoading("rejected"));
        assertNotNull(cache.loadProfile("rejected", false, () -> profile("retry"), Runnable::run).join());
    }

    @Test public void fixedDefaultModeSharesPlayerAndSkullQueries() {
        ProfileCache cache = new ProfileCache();
        ArrayDeque<Runnable> queue = new ArrayDeque<>();
        CompletableFuture<UserProfile> player = cache.loadProfile("same-user", false, () -> profile("shared"), queue::add);
        CompletableFuture<UserProfile> skull = cache.loadProfile("same-user", true, () -> { throw new AssertionError("duplicate skull query"); }, queue::add);
        assertEquals(1, queue.size());
        queue.remove().run();
        assertSame(player.join(), skull.join());
    }

    @Test public void nonDefaultModeKeepsDifferentSkullStopRulesSeparate() {
        boolean original = CustomSkinLoader.config.forceLoadAllTextures;
        try {
            CustomSkinLoader.config.forceLoadAllTextures = false;
            ProfileCache cache = new ProfileCache();
            ArrayDeque<Runnable> queue = new ArrayDeque<>();
            CompletableFuture<UserProfile> player = cache.loadProfile("separate-user", false, () -> profile("player"), queue::add);
            CompletableFuture<UserProfile> skull = cache.loadProfile("separate-user", true, () -> profile("skull"), queue::add);
            assertEquals(2, queue.size());
            while (!queue.isEmpty()) queue.remove().run();
            assertEquals("https://memory.invalid/player", player.join().skinUrl);
            assertEquals("https://memory.invalid/skull", skull.join().skinUrl);
        } finally { CustomSkinLoader.config.forceLoadAllTextures = original; }
    }

    @Test public void capacityPressureCannotEvictAnInFlightClaim() {
        ProfileCache cache = new ProfileCache(1, TimeUnit.MINUTES.toNanos(1), System::nanoTime);
        ArrayDeque<Runnable> queue = new ArrayDeque<>();
        CompletableFuture<UserProfile> owner = cache.loadProfile("active", false, () -> profile("active"), queue::add);
        cache.updateCache("active", profile("old"), false);
        cache.updateCache("other", profile("other"), false);
        CompletableFuture<UserProfile> follower = cache.loadProfile("active", false, () -> { throw new AssertionError("claim was evicted"); }, queue::add);
        assertEquals(1, queue.size());
        assertTrue(cache.isLoading("active"));
        queue.remove().run();
        assertSame(owner.join(), follower.join());
        assertFalse(cache.isLoading("active"));
    }

    @Test public void staleCompletedProfileRemainsAvailableForNonRefreshingSkullReads() throws Exception {
        ProfileCache cache = new ProfileCache();
        UserProfile stored = profile("stale");
        cache.updateCache("skull-stale", stored, false);
        Object record = entries(cache).get("skull-stale");
        Field expiry = record.getClass().getDeclaredField("expiryTime"); expiry.setAccessible(true); expiry.setLong(record, 1L);
        assertSame(stored, cache.getProfile("skull-stale"));
        assertNull(cache.getReadyProfile("skull-stale"));
    }

    @Test public void emptyLoadListDoesNotLeakAnInFlightClaim() throws Exception {
        List<SkinSiteProfile> sites = CustomSkinLoader.config.loadlist;
        GameProfile user = new GameProfile(UUID.randomUUID(), "R3EmptySources");
        try {
            CustomSkinLoader.config.loadlist = List.of();
            assertNull(CustomSkinLoader.loadProfile0(user, false));
            Field field = CustomSkinLoader.class.getDeclaredField("profileCache"); field.setAccessible(true);
            assertFalse(((ProfileCache) field.get(null)).isLoading(user.toString()));
        } finally { CustomSkinLoader.config.loadlist = sites; }
    }

    @Test public void concurrentClaimantsRegisterOnlyOneOwner() throws Exception {
        ProfileCache cache = new ProfileCache();
        ConcurrentLinkedQueue<Runnable> queue = new ConcurrentLinkedQueue<>();
        AtomicInteger loads = new AtomicInteger();
        List<Future<CompletableFuture<UserProfile>>> claimants = new ArrayList<>();
        try (ExecutorService callers = Executors.newFixedThreadPool(8)) {
            for (int i = 0; i < 64; i++) {
                claimants.add(callers.submit(() -> cache.loadProfile("parallel-claim", false,
                        () -> { loads.incrementAndGet(); return profile("single-owner"); }, queue::add)));
            }
            List<CompletableFuture<UserProfile>> results = new ArrayList<>();
            for (Future<CompletableFuture<UserProfile>> claimant : claimants) results.add(claimant.get(3, TimeUnit.SECONDS));
            assertEquals("Claim registration must be atomic", 1, queue.size());
            queue.remove().run();
            UserProfile result = results.get(0).join();
            for (CompletableFuture<UserProfile> future : results) assertSame(result, future.join());
            assertEquals(1, loads.get());
            assertFalse(cache.isLoading("parallel-claim"));
        }
    }

    @Test public void localProfileCacheAlsoHasCapacityAndIdleEviction() throws Exception {
        AtomicLong clock = new AtomicLong();
        ProfileCache cache = new ProfileCache(2, 100, clock::get);
        for (int i = 0; i < 5; i++) assertSame(UserProfile.NULL, cache.getLocalProfile("missing-local-" + i));
        Field field = ProfileCache.class.getDeclaredField("localProfiles"); field.setAccessible(true);
        Map<?, ?> entries = (Map<?, ?>) field.get(cache);
        assertEquals(2, entries.size());
        clock.set(101);
        assertSame(UserProfile.NULL, cache.getLocalProfile("after-idle"));
        assertEquals(1, entries.size());
    }

    private void replaceLoaders(Source source) {
        ProfileLoader.IProfileLoader loader = new ProfileLoader.IProfileLoader() {
            public UserProfile loadProfile(SkinSiteProfile site, GameProfile user) throws Exception { return source.load(site, user); }
            public boolean compare(SkinSiteProfile first, SkinSiteProfile second) { return false; }
            public String getName() { return "r3-regression-memory"; }
            public void init(SkinSiteProfile site) { }
        };
        for (String name : originalLoaders.keySet()) ProfileLoader.LOADERS.put(name, loader);
    }

    private static UserProfile profile(String path) {
        UserProfile profile = new UserProfile(); profile.skinUrl = "https://memory.invalid/" + path; return profile;
    }
    @SuppressWarnings("unchecked") private static Map<String, ?> entries(ProfileCache cache) throws Exception {
        Field field = ProfileCache.class.getDeclaredField("cachedProfiles"); field.setAccessible(true);
        return (Map<String, ?>) field.get(cache);
    }
    private interface Source { UserProfile load(SkinSiteProfile site, GameProfile user) throws Exception; }
}
