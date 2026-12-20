package id.arunika.autofish;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AutoFishConfigTest {

    @Test
    void roundTripSaveLoadAndThresholdClamping(@TempDir Path tempDir) {
        Path cfgPath = tempDir.resolve("autofish.json");
        AutoFishConfig cfg = new AutoFishConfig();
        cfg.enabled = false;
        cfg.autoRefillBait = false;
        cfg.refillBaitThreshold = 99;
        cfg.showBaitHud = false;
        cfg.idleAutoCast = false;
        cfg.patienceSeconds = 250;
        cfg.validRange = 9.0;
        cfg.catchDelayTicks = 30;
        cfg.retryDelayTicks = 500;
        cfg.save(cfgPath);

        assertTrue(Files.isRegularFile(cfgPath));

        AutoFishConfig loaded = AutoFishConfig.load(cfgPath);
        assertFalse(loaded.enabled);
        assertFalse(loaded.autoRefillBait);
        assertEquals(63, loaded.refillBaitThreshold);
        assertFalse(loaded.showBaitHud);
        assertFalse(loaded.idleAutoCast);
        assertEquals(180, loaded.patienceSeconds);
        assertEquals(5.0, loaded.validRange);
        assertEquals(20, loaded.catchDelayTicks);
        assertEquals(200, loaded.retryDelayTicks);

        loaded.refillBaitThreshold = -10;
        loaded.patienceSeconds = 1;
        loaded.validRange = Double.NaN;
        loaded.catchDelayTicks = -3;
        loaded.retryDelayTicks = 0;
        loaded.clamp();
        assertEquals(0, loaded.refillBaitThreshold);
        assertEquals(5, loaded.patienceSeconds);
        assertEquals(2.5, loaded.validRange);
        assertEquals(0, loaded.catchDelayTicks);
        assertEquals(2, loaded.retryDelayTicks);
    }

    @Test
    void upgradesLegacyConfigMissingNewSliderFields(@TempDir Path tempDir) throws Exception {
        Path legacy = tempDir.resolve("autofish-legacy.json");
        Files.writeString(legacy, """
                {
                  "enabled": false,
                  "autoRefillBait": true,
                  "refillBaitThreshold": 60,
                  "showBaitHud": true,
                  "idleAutoCast": true
                }
                """, StandardCharsets.UTF_8);
        AutoFishConfig loaded = AutoFishConfig.load(legacy);
        assertFalse(loaded.enabled);
        assertEquals(60, loaded.refillBaitThreshold);
        assertEquals(45, loaded.patienceSeconds);
        assertEquals(2.5, loaded.validRange);
        assertEquals(0, loaded.catchDelayTicks);
        assertEquals(14, loaded.retryDelayTicks);
        // [auto-storage] berkas lama dari versi 1.0.0 mendapat nilai bawaan
        assertTrue(loaded.autoStorage);
        assertTrue(loaded.disposeExcessFish);
        assertEquals(1, loaded.storageFreeSlots);
        assertEquals("pv", loaded.vaultCommand);
        assertEquals("disposal", loaded.disposalCommand);
    }

    @Test
    void storageCommandsAreCleanedUp() {
        AutoFishConfig cfg = new AutoFishConfig();
        cfg.vaultCommand = " /playervault ";
        cfg.disposalCommand = "/";
        cfg.storageFreeSlots = -4;
        cfg.storageClickDelay = 0;
        cfg.clamp();
        assertEquals("playervault", cfg.vaultCommand);
        assertEquals("disposal", cfg.disposalCommand);
        assertEquals(0, cfg.storageFreeSlots);
        assertEquals(1, cfg.storageClickDelay);
    }

    @Test
    void fallsBackToDefaultsWhenMissingOrCorrupt(@TempDir Path tempDir) throws Exception {
        Path missing = tempDir.resolve("nested/autofish.json");
        AutoFishConfig created = AutoFishConfig.load(missing);
        assertTrue(created.enabled);
        assertTrue(created.autoRefillBait);
        assertEquals(0, created.refillBaitThreshold);
        assertTrue(created.showBaitHud);
        assertTrue(created.idleAutoCast);
        assertTrue(Files.isRegularFile(missing));

        Path corrupt = tempDir.resolve("corrupt.json");
        Files.writeString(corrupt, "{ invalid json", StandardCharsets.UTF_8);
        AutoFishConfig recovered = AutoFishConfig.load(corrupt);
        assertTrue(recovered.enabled);
        assertTrue(recovered.autoRefillBait);
        assertEquals(0, recovered.refillBaitThreshold);
    }
}
