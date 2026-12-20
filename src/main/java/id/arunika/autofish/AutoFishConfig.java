package id.arunika.autofish;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Persistent AutoFish settings stored at {@code config/autofish.json}.
 */
public final class AutoFishConfig {
    private static final Logger LOGGER = LoggerFactory.getLogger("autofish");
    private static final Gson GSON = new GsonBuilder()
            .setPrettyPrinting()
            .create();

    public boolean enabled = true;
    public boolean autoRefillBait = true;
    public int refillBaitThreshold = 0;
    public boolean showBaitHud = true;
    public boolean idleAutoCast = true;
    public int patienceSeconds = 45;
    public double validRange = 2.5;
    public int catchDelayTicks = 0;
    public int retryDelayTicks = 14;
    /** [auto-storage] Simpan isi tas ke PV saat slot kosong tinggal storageFreeSlots atau kurang. */
    public boolean autoStorage = true;
    /** [auto-storage] Buang ikan yang slot PV-nya sudah 64. */
    public boolean disposeExcessFish = true;
    public int storageFreeSlots = 1;
    /** Jeda antar klik di layar PV, dalam tick. */
    public int storageClickDelay = 3;
    public String vaultCommand = "pv";
    public String disposalCommand = "disposal";

    public static Path defaultPath() {
        return FabricLoader.getInstance().getConfigDir().resolve("autofish.json");
    }

    public static AutoFishConfig loadDefault() {
        return load(defaultPath());
    }

    public void saveDefault() {
        save(defaultPath());
    }

    public static AutoFishConfig load(Path path) {
        if (Files.isRegularFile(path)) {
            try {
                String raw = Files.readString(path, StandardCharsets.UTF_8);
                AutoFishConfig loaded = GSON.fromJson(raw, AutoFishConfig.class);
                if (loaded != null) {
                    loaded.clamp();
                    return loaded;
                }
            } catch (IOException | JsonParseException ex) {
                LOGGER.warn("Failed to read config from {}, using defaults", path, ex);
            }
        }

        AutoFishConfig defaults = new AutoFishConfig();
        defaults.save(path);
        return defaults;
    }

    public void save(Path path) {
        clamp();
        try {
            Path parent = path.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(path, GSON.toJson(this) + System.lineSeparator(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            LOGGER.warn("Failed to save config to {}", path, ex);
        }
    }

    private static String command(String value, String fallback) {
        String v = value == null ? "" : value.trim();
        while (v.startsWith("/")) {
            v = v.substring(1);
        }
        return v.isEmpty() ? fallback : v;
    }

    public void clamp() {
        if (refillBaitThreshold < 0) {
            refillBaitThreshold = 0;
        } else if (refillBaitThreshold > 63) {
            refillBaitThreshold = 63;
        }
        if (patienceSeconds < 5) {
            patienceSeconds = 5;
        } else if (patienceSeconds > 180) {
            patienceSeconds = 180;
        }
        if (!Double.isFinite(validRange)) {
            validRange = 2.5;
        } else {
            validRange = Math.max(0.5, Math.min(5.0, Math.round(validRange * 10.0) / 10.0));
        }
        if (catchDelayTicks < 0) {
            catchDelayTicks = 0;
        } else if (catchDelayTicks > 20) {
            catchDelayTicks = 20;
        }
        if (retryDelayTicks < 2) {
            retryDelayTicks = 2;
        } else if (retryDelayTicks > 200) {
            retryDelayTicks = 200;
        }
        storageFreeSlots = Math.max(0, Math.min(10, storageFreeSlots));
        storageClickDelay = Math.max(1, Math.min(20, storageClickDelay));
        vaultCommand = command(vaultCommand, "pv");
        disposalCommand = command(disposalCommand, "disposal");
    }
}
