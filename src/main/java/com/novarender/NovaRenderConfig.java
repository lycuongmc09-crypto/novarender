package com.novarender;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import net.fabricmc.loader.api.FabricLoader;

/**
 * Minimal feature flag for novarender. Read from
 * {@code config/novarender.properties} (created with defaults on first run).
 *
 * <p>Every mixin checks {@link #isEnabled()} before doing anything. When
 * disabled, no vanilla bytecode is cancelled or replaced — vanilla chunk
 * meshing, upload and drawing run exactly as without this mod — so a
 * broken novarender path can always be turned off at runtime by setting
 * {@code novarender.enabled=false} and restarting. This class must stay
 * dependency-free (no Minecraft client classes) so mixins can query it
 * during early initialisation without class-loading surprises.
 */
public final class NovaRenderConfig {

    public static final String FILE_NAME = "novarender.properties";
    public static final String KEY_ENABLED = "novarender.enabled";

    private static volatile boolean enabled = true;
    private static volatile boolean loaded;

    private NovaRenderConfig() {
    }

    public static synchronized void load() {
        if (loaded) {
            return;
        }
        loaded = true;
        Path dir = FabricLoader.getInstance().getConfigDir();
        Path file = dir.resolve(FILE_NAME);
        Properties props = new Properties();
        try {
            if (Files.exists(file)) {
                try (InputStream in = Files.newInputStream(file)) {
                    props.load(in);
                }
                enabled = Boolean.parseBoolean(props.getProperty(KEY_ENABLED, "true").trim());
            } else {
                props.setProperty(KEY_ENABLED, "true");
                try {
                    Files.createDirectories(dir);
                } catch (IOException ignored) {
                    // Best-effort only; defaults stay enabled in memory.
                }
                try (OutputStream out = Files.newOutputStream(file)) {
                    props.store(out, "novarender feature flags (restart required to change)");
                } catch (IOException ignored) {
                    // Best-effort only.
                }
            }
        } catch (IOException ignored) {
            // Missing/unreadable config: keep in-memory default (enabled).
        }
    }

    /** Master switch: false means every mixin becomes a vanilla no-op. */
    public static boolean isEnabled() {
        if (!loaded) {
            load();
        }
        return enabled;
    }
}
