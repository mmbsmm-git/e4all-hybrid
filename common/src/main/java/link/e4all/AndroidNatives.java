package link.e4all;

import link.e4all.natives.BundledNatives;
import link.e4all.natives.NativePlatform;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.CompletableFuture;

/**
 * Android native preparation.
 *
 * Two independent stacks are prepared here:
 *  - BundledNatives (iroh, Bionic) -> used by the direct P2P host mode.
 *  - libnetty_quiche.so + libc++_shared.so -> used by the RELAY host mode's QUIC tunnel.
 *
 * The class name must stay AndroidNatives: libcxxpreload.so exports
 * Java_link_e4all_AndroidNatives_preloadCxx0 as a JNI symbol.
 */
public final class AndroidNatives {
    private static final String QUICHE_NATIVE = "/assets/e4all/natives/android-aarch64/libnetty_quiche.so";

    private static volatile boolean prepared = false;
    private static volatile boolean quicheNativeAvailable = false;

    private AndroidNatives() {}

    public static synchronized void prepare() {
        if (prepared) return;
        prepared = true;
        if (AndroidDetector.isAndroid()) {
            BundledNatives.prepare();
            prepareQuiche();
        }
    }

    private static void prepareQuiche() {
        try {
            Path targetDir = pickWritableExecDir();
            if (targetDir == null) {
                E4allClient.LOGGER.error("e4all: Android detected but no writable directory for native libraries; "
                        + "RELAY mode will fail. Check that the launcher's java.io.tmpdir is writable.");
                return;
            }
            quicheNativeAvailable = "aarch64".equals(System.getProperty("os.arch"))
                    && extractNative(QUICHE_NATIVE, targetDir, "link.e4mc.native_path", "quiche");
            preloadCxxRuntime(targetDir);
            E4allClient.LOGGER.info("e4all: Android Bionic QUIC native prepared: {}", quicheNativeAvailable);
        } catch (Throwable t) {
            E4allClient.LOGGER.error("e4all: Failed to prepare Android QUIC natives", t);
            quicheNativeAvailable = false;
        }
    }

    public static boolean hasQuicheNative() {
        return quicheNativeAvailable;
    }

    public static boolean hasIrohNative() {
        return AndroidDetector.isAndroid() && BundledNatives.isLoaded();
    }

    public static CompletableFuture<Path> preparation() {
        return BundledNatives.preparation();
    }

    public static String lastError() {
        return BundledNatives.lastError();
    }

    public static NativePlatform platform() {
        return BundledNatives.platform();
    }

    public static Path cachePath() {
        return BundledNatives.cachePath();
    }

    public static Path loadPath() {
        return BundledNatives.loadedPath();
    }

    public static String hashStatus() {
        return BundledNatives.hashStatus();
    }

    public static void reportUnavailable() {
    }

    private static Path pickWritableExecDir() {
        String[] candidates = {
                System.getProperty("java.io.tmpdir"),
                System.getProperty("user.home"),
        };
        for (String raw : candidates) {
            if (raw == null || raw.isBlank()) continue;
            try {
                Path dir = Path.of(raw);
                Files.createDirectories(dir);
                if (!Files.isWritable(dir)) continue;
                Path target = dir.resolve("e4all-natives");
                Files.createDirectories(target);
                if (!Files.isWritable(target)) continue;
                return target;
            } catch (Throwable t) {
                E4allClient.LOGGER.debug("e4all: candidate dir {} unusable: {}", raw, t.toString());
            }
        }
        return null;
    }

    private static void preloadCxxRuntime(Path targetDir) {
        String resource = "/assets/e4all/natives/android-" + System.getProperty("os.arch", "") + "/libc++_shared.so";
        try (InputStream in = AndroidNatives.class.getResourceAsStream(resource)) {
            if (in == null) return;
            Path out = targetDir.resolve("libc++_shared.so");
            Files.copy(in, out, StandardCopyOption.REPLACE_EXISTING);
            String abs = out.toAbsolutePath().toString();
            try {
                System.load(abs);
            } catch (Throwable ignored) {
            }
            if (loadCxxShim(targetDir) && preloadCxx0(abs)) {
                E4allClient.LOGGER.info("e4all: preloaded libc++ runtime for Bionic natives (RTLD_GLOBAL)");
            }
        } catch (Throwable t) {
            E4allClient.LOGGER.warn("e4all: could not preload libc++ runtime, the quiche native may fail to load", t);
        }
    }

    private static boolean loadCxxShim(Path targetDir) {
        String resource = "/assets/e4all/natives/android-" + System.getProperty("os.arch", "") + "/libcxxpreload.so";
        try (InputStream in = AndroidNatives.class.getResourceAsStream(resource)) {
            if (in == null) return false;
            Path out = targetDir.resolve("libcxxpreload.so");
            Files.copy(in, out, StandardCopyOption.REPLACE_EXISTING);
            System.load(out.toAbsolutePath().toString());
            return true;
        } catch (Throwable t) {
            E4allClient.LOGGER.warn("e4all: could not load the libcxxpreload shim", t);
            return false;
        }
    }

    private static native boolean preloadCxx0(String path);

    private static boolean extractNative(String resource, Path targetDir, String propertyName, String logName) {
        try {
            Path outFile = targetDir.resolve(resource.substring(resource.lastIndexOf('/') + 1));
            try (InputStream in = AndroidNatives.class.getResourceAsStream(resource)) {
                if (in == null) {
                    E4allClient.LOGGER.debug("e4all: no bundled {} native at {}", logName, resource);
                    return false;
                }
                Files.copy(in, outFile, StandardCopyOption.REPLACE_EXISTING);
            }
            try {
                java.nio.file.attribute.PosixFileAttributeView posix =
                        Files.getFileAttributeView(outFile, java.nio.file.attribute.PosixFileAttributeView.class);
                if (posix != null) {
                    posix.setPermissions(java.nio.file.attribute.PosixFilePermissions.fromString("rwxr-xr-x"));
                }
            } catch (Throwable ignored) {
            }
            System.setProperty(propertyName, outFile.toAbsolutePath().toString());
            E4allClient.LOGGER.info("e4all: using bundled Bionic {} native: {}", logName, outFile);
            return true;
        } catch (Throwable t) {
            E4allClient.LOGGER.warn("e4all: could not prepare {} native for Android", logName, t);
            return false;
        }
    }
}
