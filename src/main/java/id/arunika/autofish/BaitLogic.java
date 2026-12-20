package id.arunika.autofish;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Magic Fishing Rod bait detection, Fish Pellet selection, HUD formatting,
 * and server-synced click state machine.
 */
public final class BaitLogic {
    public static final int WAIT_PICKUP_TIMEOUT_TICKS = 16;
    public static final int WAIT_LOAD_TIMEOUT_TICKS = 28;
    public static final int RETURN_SETTLE_TICKS = 3;
    public static final int REFILL_SUCCESS_COOLDOWN_TICKS = 12;
    public static final int REFILL_RETRY_COOLDOWN_TICKS = 45;
    public static final int REFILL_SWAP_RECOVERY_COOLDOWN_TICKS = 100;

    private BaitLogic() {
    }

    public record MagicRodBait(int count, int max) {
    }

    public record ParsedBaitLore(int count, Integer max) {
    }

    public record SlotStackCount(int slot, int count) {
    }

    public record HudFormat(String text, int argbColor) {
    }

    public sealed interface BaitHudState permits BaitHudState.None, BaitHudState.Bait, BaitHudState.Refilling, BaitHudState.NoBait {
        record None() implements BaitHudState {
        }

        record Bait(int count, int max, boolean lowNoPellets) implements BaitHudState {
        }

        record Refilling() implements BaitHudState {
        }

        record NoBait() implements BaitHudState {
        }
    }

    public sealed interface BaitRefillPhase permits
            BaitRefillPhase.Idle,
            BaitRefillPhase.WaitPickup,
            BaitRefillPhase.WaitLoad,
            BaitRefillPhase.ReturnLeftover,
            BaitRefillPhase.RecoverSwap,
            BaitRefillPhase.Cooldown {

        default boolean isActive() {
            return !(this instanceof Idle || this instanceof Cooldown);
        }

        default Integer trackedRodSlot() {
            return switch (this) {
                case WaitPickup wp -> wp.rodSlot();
                case WaitLoad wl -> wl.rodSlot();
                case RecoverSwap rs -> rs.rodSlot();
                default -> null;
            };
        }

        record Idle() implements BaitRefillPhase {
        }

        record WaitPickup(int pelletSlot, int rodSlot, int selectedHotbar, int initialBait, int ticksWaited)
                implements BaitRefillPhase {
        }

        record WaitLoad(int pelletSlot, int rodSlot, int selectedHotbar, int initialBait, int ticksWaited)
                implements BaitRefillPhase {
        }

        record ReturnLeftover(int returnSlot, int ticksLeft) implements BaitRefillPhase {
        }

        record RecoverSwap(int rodSlot, int pelletSlot, int ticksLeft) implements BaitRefillPhase {
        }

        record Cooldown(int ticks) implements BaitRefillPhase {
        }
    }

    public sealed interface RefillStepOutput permits
            RefillStepOutput.Idle,
            RefillStepOutput.BusyWait,
            RefillStepOutput.ClickSlot,
            RefillStepOutput.Completed {
        record Idle() implements RefillStepOutput {
        }

        record BusyWait() implements RefillStepOutput {
        }

        record ClickSlot(int slot) implements RefillStepOutput {
        }

        record Completed() implements RefillStepOutput {
        }
    }

    public record RefillTickInput(
            int rodSlot,
            int selectedHotbar,
            MagicRodBait rodSlotBait,
            boolean rodSlotIsPellet,
            boolean carriedIsNone,
            boolean carriedIsPellet,
            boolean carriedIsMagicRod,
            Integer bestPelletSlot,
            Integer fallbackReturnSlot,
            boolean canStartRefill,
            int threshold
    ) {
    }

    public record RefillTransition(BaitRefillPhase nextPhase, RefillStepOutput output) {
    }

    /**
     * Strips legacy {@code §} formatting codes and trims outer whitespace.
     */
    public static String stripLegacyCodes(String input) {
        if (input == null || input.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder(input.length());
        int len = input.length();
        for (int i = 0; i < len; ) {
            int cp = input.codePointAt(i);
            i += Character.charCount(cp);
            if (cp == '\u00A7') {
                if (i < len) {
                    int next = input.codePointAt(i);
                    i += Character.charCount(next);
                }
            } else {
                out.appendCodePoint(cp);
            }
        }
        return out.toString().trim();
    }

    /**
     * Parses Magic Fishing lore lines such as {@code "Bait: 56/64 Fish Pellet"} or {@code "Bait: None"}.
     */
    public static ParsedBaitLore parseBaitLoreLine(String rawLine) {
        String clean = stripLegacyCodes(rawLine);
        int colonIdx = clean.indexOf(':');
        if (colonIdx < 0) {
            return null;
        }
        String prefix = clean.substring(0, colonIdx).trim();
        if (!prefix.equalsIgnoreCase("bait")) {
            return null;
        }
        String rest = clean.substring(colonIdx + 1).trim();
        if (rest.isEmpty()) {
            return null;
        }

        int ws = 0;
        while (ws < rest.length() && !Character.isWhitespace(rest.charAt(ws))) {
            ws++;
        }
        if (rest.substring(0, ws).equalsIgnoreCase("none")) {
            return new ParsedBaitLore(0, null);
        }

        int digitsEnd = 0;
        while (digitsEnd < rest.length() && Character.isDigit(rest.charAt(digitsEnd)) && rest.charAt(digitsEnd) < 128) {
            digitsEnd++;
        }
        if (digitsEnd == 0) {
            return null;
        }

        int cur;
        try {
            cur = Integer.parseInt(rest.substring(0, digitsEnd));
        } catch (NumberFormatException ex) {
            return null;
        }

        String afterCur = rest.substring(digitsEnd).trim();
        if (afterCur.startsWith("/")) {
            String afterSlash = afterCur.substring(1).trim();
            int maxEnd = 0;
            while (maxEnd < afterSlash.length() && Character.isDigit(afterSlash.charAt(maxEnd)) && afterSlash.charAt(maxEnd) < 128) {
                maxEnd++;
            }
            if (maxEnd > 0) {
                try {
                    int max = Integer.parseInt(afterSlash.substring(0, maxEnd));
                    return new ParsedBaitLore(cur, max);
                } catch (NumberFormatException ignored) {
                    // Fall through with cur only
                }
            }
        }

        return new ParsedBaitLore(cur, null);
    }

    /**
     * Evaluates Magic Fishing Rod components & lore for bait count and capacity.
     * Returns {@code null} for plain vanilla fishing rods.
     */
    public static MagicRodBait inspectMagicRodData(
            String slimefunItemId,
            Integer pdcBaitCount,
            Integer pdcLegacyBait,
            Iterable<String> loreLines
    ) {
        boolean isSfRod = "MF_MAGIC_ROD".equals(slimefunItemId);
        ParsedBaitLore loreBait = null;
        if (loreLines != null) {
            for (String line : loreLines) {
                ParsedBaitLore parsed = parseBaitLoreLine(line);
                if (parsed != null) {
                    loreBait = parsed;
                    break;
                }
            }
        }

        if (!isSfRod && loreBait == null) {
            return null;
        }

        int count;
        if (pdcBaitCount != null) {
            count = Math.max(0, pdcBaitCount);
        } else if (pdcLegacyBait != null && pdcLegacyBait == 1) {
            count = 1;
        } else if (loreBait != null) {
            count = loreBait.count();
        } else {
            count = 0;
        }

        int max = (loreBait != null && loreBait.max() != null && loreBait.max() > 0)
                ? loreBait.max()
                : 64;
        return new MagicRodBait(count, max);
    }

    /**
     * Checks whether a brown dye's Slimefun PDC / lore matches a Magic Fishing {@code Fish Pellet}.
     */
    public static boolean isFishPelletData(
            String slimefunItemId,
            String customName,
            Iterable<String> loreLines
    ) {
        if ("MF_PELLET".equals(slimefunItemId)) {
            return true;
        }
        if (customName == null || !stripLegacyCodes(customName).equalsIgnoreCase("fish pellet")) {
            return false;
        }
        if (loreLines == null) {
            return false;
        }
        StringBuilder combined = new StringBuilder();
        for (String line : loreLines) {
            if (line != null && !line.isEmpty()) {
                if (!combined.isEmpty()) {
                    combined.append(' ');
                }
                combined.append(stripLegacyCodes(line));
            }
        }
        String cleanLore = combined.toString().toLowerCase(Locale.ROOT);
        return cleanLore.contains("rod bait") || cleanLore.contains("magic fish food");
    }

    /**
     * Selects the best Fish Pellet inventory slot: prefers main inventory ({@code 9..35})
     * over hotbar/offhand ({@code 36..45}), choosing the tightest sufficient stack first.
     */
    public static Integer selectPelletSlot(List<SlotStackCount> candidates, int needed) {
        if (candidates == null || candidates.isEmpty()) {
            return null;
        }

        boolean mainHas = candidates.stream()
                .anyMatch(c -> c.count() > 0 && c.slot() >= 9 && c.slot() <= 35);
        int minNeeded = Math.max(1, needed);

        var sufficient = candidates.stream()
                .filter(c -> c.count() > 0 && (!mainHas || (c.slot() >= 9 && c.slot() <= 35)))
                .filter(c -> c.count() >= minNeeded)
                .min(Comparator.comparingInt(SlotStackCount::count).thenComparingInt(SlotStackCount::slot));
        if (sufficient.isPresent()) {
            return sufficient.get().slot();
        }

        return candidates.stream()
                .filter(c -> c.count() > 0 && (!mainHas || (c.slot() >= 9 && c.slot() <= 35)))
                .max(Comparator.comparingInt(SlotStackCount::count)
                        .thenComparing(Comparator.comparingInt(SlotStackCount::slot).reversed()))
                .map(SlotStackCount::slot)
                .orElse(null);
    }

    /**
     * Advances the bait refill state machine by one client tick.
     */
    public static RefillTransition advanceBaitRefill(BaitRefillPhase phase, RefillTickInput input) {
        if (phase instanceof BaitRefillPhase.Cooldown(int ticks)) {
            BaitRefillPhase next = ticks <= 1
                    ? new BaitRefillPhase.Idle()
                    : new BaitRefillPhase.Cooldown(ticks - 1);
            return new RefillTransition(next, new RefillStepOutput.Idle());
        }

        if (phase instanceof BaitRefillPhase.Idle) {
            if (input.canStartRefill()
                    && input.rodSlotBait() != null
                    && input.rodSlotBait().count() <= input.threshold()
                    && input.rodSlotBait().count() < input.rodSlotBait().max()
                    && input.bestPelletSlot() != null) {
                int pelletSlot = input.bestPelletSlot();
                BaitRefillPhase next = new BaitRefillPhase.WaitPickup(
                        pelletSlot,
                        input.rodSlot(),
                        input.selectedHotbar(),
                        input.rodSlotBait().count(),
                        0
                );
                return new RefillTransition(next, new RefillStepOutput.ClickSlot(pelletSlot));
            }
            return new RefillTransition(phase, new RefillStepOutput.Idle());
        }

        if (phase instanceof BaitRefillPhase.WaitPickup(
                int pelletSlot, int rodSlot, int selectedHotbar, int initialBait, int ticksWaited
        )) {
            if (input.carriedIsPellet() && ticksWaited >= 1) {
                return new RefillTransition(
                        new BaitRefillPhase.WaitLoad(pelletSlot, rodSlot, selectedHotbar, initialBait, 0),
                        new RefillStepOutput.ClickSlot(rodSlot)
                );
            }
            if (ticksWaited + 1 >= WAIT_PICKUP_TIMEOUT_TICKS) {
                if (input.carriedIsPellet()) {
                    int ret = input.fallbackReturnSlot() != null ? input.fallbackReturnSlot() : pelletSlot;
                    return new RefillTransition(
                            new BaitRefillPhase.ReturnLeftover(ret, 1),
                            new RefillStepOutput.BusyWait()
                    );
                }
                return new RefillTransition(
                        new BaitRefillPhase.Cooldown(REFILL_RETRY_COOLDOWN_TICKS),
                        new RefillStepOutput.Idle()
                );
            }
            return new RefillTransition(
                    new BaitRefillPhase.WaitPickup(pelletSlot, rodSlot, selectedHotbar, initialBait, ticksWaited + 1),
                    new RefillStepOutput.BusyWait()
            );
        }

        if (phase instanceof BaitRefillPhase.WaitLoad(
                int pelletSlot, int rodSlot, int selectedHotbar, int initialBait, int ticksWaited
        )) {
            if (input.rodSlotBait() != null && input.rodSlotBait().count() > initialBait) {
                if (input.carriedIsPellet()) {
                    int ret = input.fallbackReturnSlot() != null ? input.fallbackReturnSlot() : pelletSlot;
                    return new RefillTransition(
                            new BaitRefillPhase.ReturnLeftover(ret, RETURN_SETTLE_TICKS),
                            new RefillStepOutput.BusyWait()
                    );
                }
                return new RefillTransition(
                        new BaitRefillPhase.Cooldown(REFILL_SUCCESS_COOLDOWN_TICKS),
                        new RefillStepOutput.Completed()
                );
            }

            if (ticksWaited >= 5
                    && input.rodSlotBait() != null
                    && input.rodSlotBait().count() == initialBait) {
                if (input.carriedIsPellet()) {
                    int ret = input.fallbackReturnSlot() != null ? input.fallbackReturnSlot() : pelletSlot;
                    return new RefillTransition(
                            new BaitRefillPhase.ReturnLeftover(ret, 1),
                            new RefillStepOutput.BusyWait()
                    );
                }
                if (input.carriedIsNone()) {
                    return new RefillTransition(
                            new BaitRefillPhase.Cooldown(REFILL_RETRY_COOLDOWN_TICKS),
                            new RefillStepOutput.Idle()
                    );
                }
            }

            if (ticksWaited + 1 >= WAIT_LOAD_TIMEOUT_TICKS) {
                if (input.carriedIsMagicRod() && input.rodSlotIsPellet()) {
                    return new RefillTransition(
                            new BaitRefillPhase.RecoverSwap(rodSlot, pelletSlot, 2),
                            new RefillStepOutput.ClickSlot(rodSlot)
                    );
                }
                if (input.carriedIsPellet()) {
                    int ret = input.fallbackReturnSlot() != null ? input.fallbackReturnSlot() : pelletSlot;
                    return new RefillTransition(
                            new BaitRefillPhase.ReturnLeftover(ret, 1),
                            new RefillStepOutput.BusyWait()
                    );
                }
                return new RefillTransition(
                        new BaitRefillPhase.Cooldown(REFILL_RETRY_COOLDOWN_TICKS),
                        new RefillStepOutput.Idle()
                );
            }

            return new RefillTransition(
                    new BaitRefillPhase.WaitLoad(pelletSlot, rodSlot, selectedHotbar, initialBait, ticksWaited + 1),
                    new RefillStepOutput.BusyWait()
            );
        }

        if (phase instanceof BaitRefillPhase.ReturnLeftover(int returnSlot, int ticksLeft)) {
            if (input.carriedIsNone()) {
                return new RefillTransition(
                        new BaitRefillPhase.Cooldown(REFILL_SUCCESS_COOLDOWN_TICKS),
                        new RefillStepOutput.Completed()
                );
            }
            if (ticksLeft > 1) {
                return new RefillTransition(
                        new BaitRefillPhase.ReturnLeftover(returnSlot, ticksLeft - 1),
                        new RefillStepOutput.BusyWait()
                );
            }
            int slot = input.fallbackReturnSlot() != null ? input.fallbackReturnSlot() : returnSlot;
            return new RefillTransition(
                    new BaitRefillPhase.Cooldown(REFILL_SUCCESS_COOLDOWN_TICKS),
                    new RefillStepOutput.ClickSlot(slot)
            );
        }

        if (phase instanceof BaitRefillPhase.RecoverSwap(int ignoredRodSlot, int pelletSlot, int ticksLeft)) {
            if (input.carriedIsNone()) {
                return new RefillTransition(
                        new BaitRefillPhase.Cooldown(REFILL_SWAP_RECOVERY_COOLDOWN_TICKS),
                        new RefillStepOutput.Idle()
                );
            }
            if (ticksLeft > 1) {
                return new RefillTransition(
                        new BaitRefillPhase.RecoverSwap(input.rodSlot(), pelletSlot, ticksLeft - 1),
                        new RefillStepOutput.BusyWait()
                );
            }
            if (input.carriedIsPellet()) {
                int slot = input.fallbackReturnSlot() != null ? input.fallbackReturnSlot() : pelletSlot;
                return new RefillTransition(
                        new BaitRefillPhase.Cooldown(REFILL_SWAP_RECOVERY_COOLDOWN_TICKS),
                        new RefillStepOutput.ClickSlot(slot)
                );
            }
            return new RefillTransition(
                    new BaitRefillPhase.Cooldown(REFILL_SWAP_RECOVERY_COOLDOWN_TICKS),
                    new RefillStepOutput.Idle()
            );
        }

        return new RefillTransition(new BaitRefillPhase.Idle(), new RefillStepOutput.Idle());
    }

    /**
     * Formats the AutoFish top-left HUD string and ARGB text color.
     */
    public static HudFormat formatHud(boolean enabled, int catches, BaitHudState baitHud, boolean showBaitHud) {
        String base = enabled ? ("AutoFish: ON (" + catches + ")") : "AutoFish: OFF";
        int offColor = 0xFFFF6666;
        int onColor = 0xFF55FF55;

        if (!showBaitHud || baitHud instanceof BaitHudState.None) {
            return new HudFormat(base, enabled ? onColor : offColor);
        }
        return switch (baitHud) {
            case BaitHudState.None ignored -> new HudFormat(base, enabled ? onColor : offColor);
            case BaitHudState.Refilling ignored -> new HudFormat(
                    base + " | Refilling...",
                    enabled ? 0xFF55EEFF : offColor
            );
            case BaitHudState.NoBait ignored -> new HudFormat(
                    base + " | NO BAIT",
                    enabled ? 0xFFFF8844 : offColor
            );
            case BaitHudState.Bait(int count, int max, boolean lowNoPellets) -> new HudFormat(
                    base + " | Bait: " + count + "/" + max,
                    !enabled ? offColor : (lowNoPellets ? 0xFFFFCC55 : onColor)
            );
        };
    }
}
