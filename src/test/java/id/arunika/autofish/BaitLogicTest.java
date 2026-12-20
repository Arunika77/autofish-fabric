package id.arunika.autofish;

import id.arunika.autofish.BaitLogic.BaitHudState;
import id.arunika.autofish.BaitLogic.BaitRefillPhase;
import id.arunika.autofish.BaitLogic.HudFormat;
import id.arunika.autofish.BaitLogic.MagicRodBait;
import id.arunika.autofish.BaitLogic.RefillStepOutput;
import id.arunika.autofish.BaitLogic.RefillTickInput;
import id.arunika.autofish.BaitLogic.SlotStackCount;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BaitLogicTest {

    @Test
    void inspectsMagicRodFromPdcAndLoreAndRejectsVanillaRod() {
        assertEquals(
                new MagicRodBait(56, 64),
                BaitLogic.inspectMagicRodData(
                        "MF_MAGIC_ROD",
                        56,
                        null,
                        List.of("§7Bait: §656§7/§664 Fish Pellet")
                )
        );

        // Custom server max-bait (e.g. 12/128) parsed from lore alongside PDC count
        assertEquals(
                new MagicRodBait(12, 128),
                BaitLogic.inspectMagicRodData(
                        "MF_MAGIC_ROD",
                        12,
                        null,
                        List.of("§7Bait: §612§7/§6128 Fish Pellet")
                )
        );

        // Empty rod with "Bait: None" -> count = 0, max = 64
        assertEquals(
                new MagicRodBait(0, 64),
                BaitLogic.inspectMagicRodData(
                        "MF_MAGIC_ROD",
                        null,
                        null,
                        List.of("§7Bait: §cNone")
                )
        );

        // Legacy byte flag counts as 1
        assertEquals(
                new MagicRodBait(1, 64),
                BaitLogic.inspectMagicRodData("MF_MAGIC_ROD", null, 1, List.of())
        );

        // Plain vanilla fishing rod (even with unrelated lore) returns null
        assertNull(BaitLogic.inspectMagicRodData(null, null, null, List.of()));
        assertNull(BaitLogic.inspectMagicRodData(null, null, null, List.of("§7Lucky Rod")));
    }

    @Test
    void detectsFishPelletViaPdcOrLoreAndRejectsVanillaBrownDye() {
        assertTrue(BaitLogic.isFishPelletData("MF_PELLET", null, List.of()));
        assertFalse(BaitLogic.isFishPelletData("MF_MAGIC_ROD", null, List.of()));

        assertTrue(BaitLogic.isFishPelletData(
                null,
                "§fFish Pellet",
                List.of("§7• Rod bait: click the rod with a pellet")
        ));
        assertFalse(BaitLogic.isFishPelletData(null, "Brown Dye", List.of()));
        assertFalse(BaitLogic.isFishPelletData(null, null, List.of()));
    }

    @Test
    void selectsBestPelletSlotPrefersMainInventoryThenTightestSufficient() {
        List<SlotStackCount> cands = List.of(
                new SlotStackCount(37, 64),
                new SlotStackCount(15, 64),
                new SlotStackCount(20, 12)
        );
        assertEquals(15, BaitLogic.selectPelletSlot(cands, 64));
        assertEquals(20, BaitLogic.selectPelletSlot(cands, 10));

        List<SlotStackCount> partials = List.of(
                new SlotStackCount(10, 8),
                new SlotStackCount(18, 24),
                new SlotStackCount(25, 24)
        );
        assertEquals(18, BaitLogic.selectPelletSlot(partials, 64));

        assertEquals(40, BaitLogic.selectPelletSlot(
                List.of(new SlotStackCount(40, 32), new SlotStackCount(36, 16)), 20));
        assertNull(BaitLogic.selectPelletSlot(List.of(), 64));
    }

    @Test
    void refillStateMachineHandlesFullRefillLeftoverAndSwapRecovery() {
        // 1. Exact 0 -> 64 refill
        BaitRefillPhase phase = new BaitRefillPhase.Idle();
        RefillTickInput inp = new RefillTickInput(
                36, 0, new MagicRodBait(0, 64), false,
                true, false, false,
                12, 12, true, 0
        );
        var t1 = BaitLogic.advanceBaitRefill(phase, inp);
        assertEquals(new RefillStepOutput.ClickSlot(12), t1.output());
        assertInstanceOf(BaitRefillPhase.WaitPickup.class, t1.nextPhase());
        phase = t1.nextPhase();

        // Next tick: cursor has pellets, waits 1-tick gap before clicking rod
        inp = new RefillTickInput(
                36, 0, new MagicRodBait(0, 64), false,
                false, true, false,
                12, 12, true, 0
        );
        var t2 = BaitLogic.advanceBaitRefill(phase, inp);
        assertEquals(new RefillStepOutput.BusyWait(), t2.output());
        phase = t2.nextPhase();

        var t3 = BaitLogic.advanceBaitRefill(phase, inp);
        assertEquals(new RefillStepOutput.ClickSlot(36), t3.output());
        assertInstanceOf(BaitRefillPhase.WaitLoad.class, t3.nextPhase());
        phase = t3.nextPhase();

        // Server resyncs rod to 64/64 and clears cursor
        inp = new RefillTickInput(
                36, 0, new MagicRodBait(64, 64), false,
                true, false, false,
                null, 12, true, 0
        );
        var t4 = BaitLogic.advanceBaitRefill(phase, inp);
        assertEquals(new RefillStepOutput.Completed(), t4.output());
        assertEquals(new BaitRefillPhase.Cooldown(BaitLogic.REFILL_SUCCESS_COOLDOWN_TICKS), t4.nextPhase());

        // 2. Partial refill (50 -> 64) settles and returns leftover to slot 12
        BaitRefillPhase phase2 = new BaitRefillPhase.Idle();
        RefillTickInput inp2 = new RefillTickInput(
                36, 0, new MagicRodBait(50, 64), false,
                true, false, false,
                12, 12, true, 50
        );
        var p1 = BaitLogic.advanceBaitRefill(phase2, inp2);
        assertEquals(new RefillStepOutput.ClickSlot(12), p1.output());
        phase2 = p1.nextPhase();

        inp2 = new RefillTickInput(
                36, 0, new MagicRodBait(50, 64), false,
                false, true, false,
                12, 12, true, 50
        );
        phase2 = BaitLogic.advanceBaitRefill(phase2, inp2).nextPhase();
        phase2 = BaitLogic.advanceBaitRefill(phase2, inp2).nextPhase();

        inp2 = new RefillTickInput(
                36, 0, new MagicRodBait(64, 64), false,
                false, true, false,
                12, 12, true, 50
        );
        var loadedWithLeftover = BaitLogic.advanceBaitRefill(phase2, inp2);
        assertEquals(new RefillStepOutput.BusyWait(), loadedWithLeftover.output());
        assertInstanceOf(BaitRefillPhase.ReturnLeftover.class, loadedWithLeftover.nextPhase());
        phase2 = loadedWithLeftover.nextPhase();

        for (int i = 0; i < BaitLogic.RETURN_SETTLE_TICKS - 1; i++) {
            var wait = BaitLogic.advanceBaitRefill(phase2, inp2);
            assertEquals(new RefillStepOutput.BusyWait(), wait.output());
            phase2 = wait.nextPhase();
        }
        var returnClick = BaitLogic.advanceBaitRefill(phase2, inp2);
        assertEquals(new RefillStepOutput.ClickSlot(12), returnClick.output());

        // 3. Vanilla swap recovery
        BaitRefillPhase swapPhase = new BaitRefillPhase.WaitLoad(
                12, 36, 0, 0, BaitLogic.WAIT_LOAD_TIMEOUT_TICKS - 1);
        RefillTickInput swapInp = new RefillTickInput(
                36, 0, null, true,
                false, false, true,
                null, 12, true, 0
        );
        var swapRes = BaitLogic.advanceBaitRefill(swapPhase, swapInp);
        assertEquals(new RefillStepOutput.ClickSlot(36), swapRes.output());
        assertInstanceOf(BaitRefillPhase.RecoverSwap.class, swapRes.nextPhase());
    }

    @Test
    void formatsHudLabelsAndColors() {
        assertEquals(
                new HudFormat("AutoFish: ON (12) | Bait: 45/64", 0xFF55FF55),
                BaitLogic.formatHud(true, 12, new BaitHudState.Bait(45, 64, false), true)
        );
        assertEquals(
                new HudFormat("AutoFish: ON (12) | Bait: 3/64", 0xFFFFCC55),
                BaitLogic.formatHud(true, 12, new BaitHudState.Bait(3, 64, true), true)
        );
        assertEquals(
                new HudFormat("AutoFish: ON (12) | Refilling...", 0xFF55EEFF),
                BaitLogic.formatHud(true, 12, new BaitHudState.Refilling(), true)
        );
        assertEquals(
                new HudFormat("AutoFish: ON (12) | NO BAIT", 0xFFFF8844),
                BaitLogic.formatHud(true, 12, new BaitHudState.NoBait(), true)
        );
        assertEquals(
                new HudFormat("AutoFish: OFF | Bait: 10/64", 0xFFFF6666),
                BaitLogic.formatHud(false, 12, new BaitHudState.Bait(10, 64, false), true)
        );
        assertEquals(
                new HudFormat("AutoFish: ON (12)", 0xFF55FF55),
                BaitLogic.formatHud(true, 12, new BaitHudState.Bait(45, 64, false), false)
        );
    }
}
