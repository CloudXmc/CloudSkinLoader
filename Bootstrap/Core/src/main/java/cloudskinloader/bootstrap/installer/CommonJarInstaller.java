package cloudskinloader.bootstrap.installer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;

import cloudskinloader.bootstrap.BootstrapLogger;
import cloudskinloader.bootstrap.mapping.Parser;
import org.apache.logging.log4j.Logger;

public final class CommonJarInstaller {
    private static final String COMMON_JAR = "CloudSkinLoader-Common.jar";
    private static final String MAPPING_RESOURCE = "/cloudskinloader/mapping.xml";
    private static final Parser TSRG_PARSER = new Parser();
    private static final Logger LOGGER = BootstrapLogger.LOGGER;

    private CommonJarInstaller() {
    }

    public static Path releaseCommonJar(Path gameDirectory, String mappingType) throws Exception {
        InputStream mappingStream = CommonJarInstaller.class.getResourceAsStream(MAPPING_RESOURCE);
        if (mappingStream == null) {
            throw new IOException("Could not find bundled mapping resource " + MAPPING_RESOURCE);
        }

        try (InputStream mappingInputStream = mappingStream) {
            Path coreDirectory = gameDirectory.resolve("CloudSkinLoader").resolve("Core");
            Files.createDirectories(coreDirectory);

            String resourceName = "/META-INF/jar-jar/" + COMMON_JAR;
            InputStream jarStream = CommonJarInstaller.class.getResourceAsStream(resourceName);
            if (jarStream == null) {
                throw new IOException("Could not find bundled jar resource " + resourceName);
            }

            try (InputStream jarInputStream = jarStream) {
                NestedJarRemapper remapper = new NestedJarRemapper(TSRG_PARSER.parse(mappingInputStream, mappingType));
                Path temporaryJar = Files.createTempFile(coreDirectory, "CloudSkinLoader-Common-", ".tmp");
                try {
                    try (OutputStream outputStream = Files.newOutputStream(temporaryJar)) {
                        remapper.remapJar(jarInputStream, outputStream);
                    }
                    String digest = sha256(temporaryJar);
                    Path jarPath = coreDirectory.resolve("CloudSkinLoader-Common-" + digest + ".jar");
                    if (Files.exists(jarPath, LinkOption.NOFOLLOW_LINKS)) {
                        verifyPublishedJar(jarPath, digest);
                    } else {
                        try {
                            // 并发创建同一地址时只可能原子发布相同完整字节，绝不截断读者使用的 JAR。
                            Files.move(temporaryJar, jarPath, StandardCopyOption.ATOMIC_MOVE);
                        } catch (AtomicMoveNotSupportedException unsupported) {
                            // 非原子文件系统使用本实例独占路径，返回前才完成移动，不让另一实例复用半写内容。
                            jarPath = coreDirectory.resolve("CloudSkinLoader-Common-" + digest + "-" + UUID.randomUUID() + ".jar");
                            Files.move(temporaryJar, jarPath);
                        } catch (IOException concurrentPublication) {
                            if (!Files.exists(jarPath, LinkOption.NOFOLLOW_LINKS)) {
                                throw concurrentPublication;
                            }
                            verifyPublishedJar(jarPath, digest);
                        }
                    }
                    LOGGER.info("Released CustomSkinLoader Common jar to " + BootstrapLogger.formatPath(jarPath));
                    return jarPath;
                } finally {
                    Files.deleteIfExists(temporaryJar);
                }
            }
        }
    }

    private static void verifyPublishedJar(Path path, String expectedDigest) throws IOException {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || !expectedDigest.equals(sha256(path))) {
            throw new IOException("Refusing to overwrite corrupt immutable Common jar " + path);
        }
    }

    private static String sha256(Path path) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IOException("SHA-256 is unavailable", impossible);
        }
        try (InputStream input = Files.newInputStream(path)) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) {
                digest.update(buffer, 0, count);
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }
}
