package cloudskinloader;

import java.io.File;
import java.util.LinkedList;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;

import com.google.common.collect.ImmutableMap;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.minecraft.MinecraftProfileTexture;
import cloudskinloader.config.Config;
import cloudskinloader.config.SkinSiteProfile;
import cloudskinloader.loader.GameProfileLoader;
import cloudskinloader.loader.ProfileLoader;
import cloudskinloader.log.LogManager;
import cloudskinloader.log.Logger;
import cloudskinloader.profile.ModelManager0;
import cloudskinloader.profile.ProfileCache;
import cloudskinloader.profile.UserProfile;
import cloudskinloader.utils.MinecraftUtil;
import cloudskinloader.utils.TextureUtil;
import cloudskinloader.utils.ThreadPoolFactory;

/**
 * Custom skin loader mod for Minecraft.
 *
 * @author Jeremy Lam [JLChnToZ] 2013-2014 & Alexander Xia [xfl03] 2014-2023
 * @version @MOD_FULL_VERSION@
 */
public class CustomSkinLoader {
    public static final String CustomSkinLoader_VERSION = "@MOD_VERSION@";
    public static final String CustomSkinLoader_FULL_VERSION = "@MOD_FULL_VERSION@";
    public static final int CustomSkinLoader_BUILD_NUMBER = Integer.parseInt("@MOD_BUILD_NUMBER@");

    public static final File
            DATA_DIR = new File(MinecraftUtil.getMinecraftDataDir(), "CloudSkinLoader"),
            LOG_FILE = new File(DATA_DIR, "CustomSkinLoader.log"),
            CONFIG_FILE = new File(DATA_DIR, "CustomSkinLoader.json");

    public static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    public static final Logger logger = initLogger();
    public static final Config config = initConfig();

    private static final ProfileCache profileCache = new ProfileCache();

    public static final ExecutorService THREAD_POOL = ThreadPoolFactory.create(config.threadPoolSize, false);
    public static final ExecutorService PROFILE_THREAD_POOL = ThreadPoolFactory.create(config.loadlist.size() * config.threadPoolSize, true);

    public static void loadProfileTextures(Runnable runnable) {
        THREAD_POOL.execute(runnable);
    }

    //For User Skin
    public static UserProfile loadProfile(GameProfile gameProfile) {
        String username = TextureUtil.AuthlibField.GAME_PROFILE_NAME.get(gameProfile);
        String credential = MinecraftUtil.getCredential(gameProfile);

        String tempName = Thread.currentThread().getName();
        Thread.currentThread().setName(username + " <" + TextureUtil.AuthlibField.GAME_PROFILE_ID.get(gameProfile) + ">"); // Change Thread Name

        try {
            // Fix: http://hopper.minecraft.net/crashes/minecraft/MCX-2773713
            if (username == null || username.isEmpty() || username.equals(" ")) {
                return ModelManager0.toUserProfile(GameProfileLoader.getTextures(TextureUtil.AuthlibField.GAME_PROFILE_PROPERTIES.get(gameProfile)));
            }
            UserProfile profile = profileCache.loadProfile(credential, false, () -> {
                // 成为任务所有者后再检查缓存，覆盖上一批刚完成的交接窗口。
                UserProfile cached = profileCache.getReadyProfile(credential);
                if (cached != null) {
                    logger.info("Cached profile will be used.");
                    logger.info(cached.toString(profileCache.getExpiry(credential)));
                    return cached;
                }
                return loadProfileSources(gameProfile, false);
            }, Runnable::run).join();
            return profile == null ? new UserProfile() : profile;
        } finally {
            Thread.currentThread().setName(tempName);
        }
    }

    //Core
    public static UserProfile loadProfile0(GameProfile gameProfile, boolean isSkull) {
        return profileCache.loadProfile(MinecraftUtil.getCredential(gameProfile), isSkull,
                () -> loadProfileSources(gameProfile, isSkull), Runnable::run).join();
    }

    private static UserProfile loadProfileSources(GameProfile gameProfile, boolean isSkull) {
        String username = TextureUtil.AuthlibField.GAME_PROFILE_NAME.get(gameProfile);
        String credential = MinecraftUtil.getCredential(gameProfile);

        long time = System.currentTimeMillis();
        logger.info("Loading " + username + "'s profile.");
        if (config.loadlist == null || config.loadlist.isEmpty()) {
            logger.info("LoadList is Empty.");
            return null;
        }

        int size = config.loadlist.size();
        LinkedList<CompletableFuture<UserProfile>> profileGetters = new LinkedList<>();
        UserProfile profile0 = new UserProfile();
        for (int i = 0; i < size; i++) {
            SkinSiteProfile ssp = config.loadlist.get(i);
            logger.info((i + 1) + "/" + size + " Try to load profile from '" + ssp.name + "'.");
            if (ssp.type == null) {
                logger.info("The type of '" + ssp.name + "' is null.");
                continue;
            }
            ProfileLoader.IProfileLoader loader = ProfileLoader.LOADERS.get(ssp.type.toLowerCase());
            if (loader == null) {
                logger.info("Type '" + ssp.type + "' is not defined.");
                continue;
            }
            profileGetters.add(CompletableFuture.supplyAsync(() -> {
                String tempName = Thread.currentThread().getName();
                Thread.currentThread().setName(username + " <" + TextureUtil.AuthlibField.GAME_PROFILE_ID.get(gameProfile) + "> (" + ssp.name + ")"); // Change Thread Name
                UserProfile profile = null;
                try {
                    try {
                        profile = loader.loadProfile(ssp, gameProfile);
                    } catch (Exception e) {
                        logger.warning("Exception occurs while loading.");
                        logger.warning(e);
                        if (e.getCause() != null) {
                            logger.warning("Caused By:");
                            logger.warning(e.getCause());
                        }
                    }
                    return profile;
                } finally {
                    Thread.currentThread().setName(tempName);
                }
            }, PROFILE_THREAD_POOL));
        }

        for (CompletableFuture<UserProfile> profileGetter : profileGetters) {
            UserProfile profile = profileGetter.join();
            if (profile == null) {
                continue;
            }
            profile0.mix(profile);
            if (isSkull && !profile0.hasSkinUrl()) {
                continue;
            }
            if (!config.forceLoadAllTextures) {
                break;
            }
            if (profile0.isFull()) {
                break;
            }
        }

        if (!profile0.isEmpty()) {
            logger.info(username + "'s profile loaded. (" + (System.currentTimeMillis() - time) + "ms)");
            if (!config.enableCape) {
                profile0.capeUrl = null;
            }
            profileCache.updateCache(credential, profile0);
            logger.info(profile0.toString(profileCache.getExpiry(credential)));
            return profile0;
        }
        logger.info(username + "'s profile not found in load list. (" + (System.currentTimeMillis() - time) + "ms)");

        if (config.enableLocalProfileCache) {
            UserProfile profile = profileCache.getLocalProfile(credential);
            if (profile == null || profile.equals(UserProfile.NULL)) {
                logger.info(username + "'s LocalProfile not found.");
            } else {
                profileCache.updateCache(credential, profile, false);
                logger.info(username + "'s LocalProfile will be used.");
                logger.info(profile.toString(profileCache.getExpiry(credential)));
                return profile;
            }
        }
        return null;
    }

    public final static Map<MinecraftProfileTexture.Type, MinecraftProfileTexture> INCOMPLETED = ImmutableMap.of();
    //For Skull
    public static Map<MinecraftProfileTexture.Type, MinecraftProfileTexture> loadProfileFromCache(final GameProfile gameProfile) {
        String username = TextureUtil.AuthlibField.GAME_PROFILE_NAME.get(gameProfile);
        String credential = MinecraftUtil.getCredential(gameProfile);

        //CustomSkinLoader needs username to load standard skin, if username not exist, only textures in NBT can be used
        //Authlib 3.11.50 makes empty username to " "
        if (username == null || username.isEmpty() || username.equals(" ") || credential == null) {
            return GameProfileLoader.getTextures(TextureUtil.AuthlibField.GAME_PROFILE_PROPERTIES.get(gameProfile));
        }
        UserProfile cached = config.forceUpdateSkull ? profileCache.getReadyProfile(credential) : profileCache.getProfile(credential);
        if (cached != null) return ModelManager0.fromUserProfile(cached);
        if (!profileCache.isLoading(credential)) {
            // 快速检查只用于减少轮询分配；真正的任务归属由 loadProfile 原子登记。
            profileCache.loadProfile(credential, true, () -> {
                String tempName = Thread.currentThread().getName();
                Thread.currentThread().setName(username + "'s skull");
                try {
                    UserProfile available = config.forceUpdateSkull ? profileCache.getReadyProfile(credential) : profileCache.getProfile(credential);
                    return available != null ? available : loadProfileSources(gameProfile, true);
                } finally {
                    Thread.currentThread().setName(tempName);
                }
            }, THREAD_POOL).whenComplete((profile, failure) -> {
                if (failure != null) logger.warning("Failed to load skull profile: " + failure);
            });
        }
        return INCOMPLETED;
    }

    private static Logger initLogger() {
        LogManager.setLogFile(LOG_FILE.toPath());
        Logger logger = LogManager.getLogger("Core");
        logger.info("CustomSkinLoader " + CustomSkinLoader_FULL_VERSION);
        logger.info("DataDir: " + DATA_DIR.getAbsolutePath());
        logger.info("Operating System: " + System.getProperty("os.name") + " (" + System.getProperty("os.arch") + ") version " + System.getProperty("os.version"));
        logger.info("Java Version: " + System.getProperty("java.version") + ", " + System.getProperty("java.vendor"));
        logger.info("Java VM Version: " + System.getProperty("java.vm.name") + " (" + System.getProperty("java.vm.info") + "), " + System.getProperty("java.vm.vendor"));
        logger.info("Minecraft: " + MinecraftUtil.getMinecraftMainVersion() + " (" + MinecraftUtil.getLoaderName() + " " + MinecraftUtil.getLoaderVersion() + ")");
        return logger;
    }

    /**
     * Create <code>Config</code> object.
     * To use <code>logger</code>, please make sure call this function after <code>initLogger</code>.
     *
     * @return <code>Config</code>
     */
    private static Config initConfig() {
        Config config = Config.loadConfig0();
        logger.enableLogStdOut = config.enableLogStdOut;
        return config;
    }
}
