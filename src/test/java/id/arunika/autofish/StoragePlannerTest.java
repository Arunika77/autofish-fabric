package id.arunika.autofish;

import id.arunika.autofish.StoragePlanner.Cell;
import id.arunika.autofish.StoragePlanner.Kind;
import id.arunika.autofish.StoragePlanner.Step;
import id.arunika.autofish.StoragePlanner.View;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** [uji-pilah] Menjalankan langkah StoragePlanner pada tiruan layar peti sampai selesai. */
class StoragePlannerTest {
    private static final Set<Integer> ROD = Set.of(0);

    private static String fish(int i) {
        return FishCatalog.ids().get(i);
    }

    private static Cell f(int i, int count) {
        return new Cell(Kind.FISH, fish(i), i, count, 64);
    }

    private static Cell pellet(int count) {
        return new Cell(Kind.PELLET, null, 9000, count, 64);
    }

    private static Cell other(int key, int count) {
        return new Cell(Kind.OTHER, null, 9100 + key, count, 64);
    }

    /** Tiruan layar: klik kiri dan shift-klik dengan aturan Minecraft. */
    private static final class Sim {
        List<Cell> top;
        final List<Cell> inv = new ArrayList<>(Collections.nCopies(36, Cell.EMPTY));
        Cell hand = Cell.EMPTY;
        int clicks;

        Sim(int topSize) {
            openNew(topSize);
            inv.set(0, new Cell(Kind.KEEP, null, 1, 1, 1));
        }

        void openNew(int size) {
            top = new ArrayList<>(Collections.nCopies(size, Cell.EMPTY));
        }

        View view() {
            return new View(top, inv, hand, ROD);
        }

        Step run(Function<View, Step> plan) {
            for (int guard = 0; guard < 500; guard++) {
                Step s = plan.apply(view());
                if (!(s instanceof Step.Click(boolean onTop, int index, boolean quick))) {
                    return s;
                }
                assertTrue(onTop || !ROD.contains(index), "pancingan tidak boleh diklik");
                clicks++;
                if (quick) {
                    shift(onTop ? top : inv, index, onTop ? inv : top);
                } else {
                    left(onTop ? top : inv, index);
                }
            }
            throw new AssertionError("langkah tidak pernah selesai");
        }

        private void left(List<Cell> side, int i) {
            Cell c = side.get(i);
            if (hand.isEmpty() || c.isEmpty() || c.key() != hand.key()) {
                side.set(i, hand);
                hand = c;
                return;
            }
            int moved = Math.min(hand.count(), c.max() - c.count());
            side.set(i, with(c, c.count() + moved));
            hand = with(hand, hand.count() - moved);
        }

        private static void shift(List<Cell> from, int i, List<Cell> to) {
            Cell c = from.get(i);
            for (int pass = 0; pass < 2; pass++) {
                for (int t = 0; t < to.size() && c.count() > 0; t++) {
                    Cell d = to.get(t);
                    boolean ok = pass == 0 ? !d.isEmpty() && d.key() == c.key() : d.isEmpty();
                    if (ok) {
                        int have = d.isEmpty() ? 0 : d.count();
                        int moved = Math.min(c.count(), c.max() - have);
                        if (moved > 0) {
                            to.set(t, with(c, have + moved));
                            c = with(c, c.count() - moved);
                        }
                    }
                }
            }
            from.set(i, c);
        }

        private static Cell with(Cell c, int n) {
            return n <= 0 ? Cell.EMPTY : new Cell(c.kind(), c.fishId(), c.key(), n, c.max());
        }

        Map<Integer, Integer> totals() {
            Map<Integer, Integer> m = new HashMap<>();
            for (List<Cell> side : List.of(top, inv, List.of(hand))) {
                for (Cell c : side) {
                    if (!c.isEmpty()) {
                        m.merge(c.key(), c.count(), Integer::sum);
                    }
                }
            }
            return m;
        }
    }

    // ------------------------------------------------ katalog

    @Test
    void catalogHas285FishEachWithItsOwnSlot() {
        List<String> ids = FishCatalog.ids();
        assertEquals(285, ids.size());
        assertEquals(213, ids.stream().filter(i -> !i.startsWith("MF_FISH_SF_")).count());
        assertEquals(285, new HashSet<>(ids.stream().map(FishCatalog::lockOf).toList()).size());
        for (String id : ids) {
            FishCatalog.Lock l = FishCatalog.lockOf(id);
            assertTrue(l.vault() >= 1 && l.vault() <= 6);
            assertEquals(id, FishCatalog.ownerOf(l.vault(), l.slot()));
        }
        assertNull(FishCatalog.ownerOf(6, 53));
        assertNull(FishCatalog.lockOf("MF_FISH_BELUM_ADA"));
    }

    /** Urutan katalog adalah kontrak dengan isi PV yang sudah ada; uji ini gagal kalau ada yang mengurutkannya ulang. */
    @Test
    void catalogOrderIsPinned() {
        assertEquals(new FishCatalog.Lock(1, 0), FishCatalog.lockOf("MF_FISH_COAL"));
        assertEquals(new FishCatalog.Lock(6, 14), FishCatalog.lockOf("MF_FISH_SF_CARBONADO"));
        assertEquals(PINNED_ORDER_HASH, String.join(",", FishCatalog.ids().subList(0, 285)).hashCode());
    }

    private static final int PINNED_ORDER_HASH = -1063362889;

    // ------------------------------------------------ mengenali layar

    @Test
    void recognisesVaultScreens() {
        assertEquals(3, StoragePlanner.vaultFromMessage("§7[PlayerVaults]: Opening vault 3 §8(§7x§r2§8)"));
        assertNull(StoragePlanner.vaultFromMessage("[PlayerVaults]: You don't have permission for that!"));
        assertTrue(StoragePlanner.isVaultScreen("§4Vault #3", null, 3));
        assertFalse(StoragePlanner.isVaultScreen("Vault #13", null, 3));
        assertFalse(StoragePlanner.isVaultScreen("Vault #3", 2, 3), "pesan server lebih dipercaya");
        assertTrue(StoragePlanner.isVaultScreen("Brankas Kebat", 3, 3));
        assertFalse(StoragePlanner.isVaultScreen("Shop 3", null, 3));
        assertFalse(StoragePlanner.isVaultScreen("Large Chest", null, 3));
    }

    @Test
    void disposalScreenMustBeNamedAndEmpty() {
        List<Cell> empty = Collections.nCopies(36, Cell.EMPTY);
        List<Cell> filled = new ArrayList<>(empty);
        filled.set(5, other(1, 1));
        assertTrue(StoragePlanner.isDisposalMessage("Opening disposal menu... §8(§7x§r2§8)"));
        assertTrue(StoragePlanner.isDisposalScreen("Disposal", false, empty));
        assertTrue(StoragePlanner.isDisposalScreen("Tempat", true, empty));
        assertFalse(StoragePlanner.isDisposalScreen("Vault #1", false, empty));
        assertFalse(StoragePlanner.isDisposalScreen("Disposal", true, filled));
    }

    // ------------------------------------------------ PV ikan

    @Test
    void fishGoesToItsLockedSlotAndOverflowStaysInInventory() {
        Sim s = new Sim(54);
        s.top.set(7, f(7, 60));
        s.inv.set(5, f(7, 10));
        s.inv.set(20, f(7, 3));
        s.inv.set(9, f(53, 12));
        s.inv.set(10, f(54, 5)); // milik PV 2
        assertEquals(new Step.Done(false), s.run(v -> StoragePlanner.fishStep(v, 1, Set.of())));
        assertEquals(64, s.top.get(7).count());
        assertEquals(12, s.top.get(53).count());
        assertEquals(9, s.inv.get(5).count() + s.inv.get(20).count());
        assertEquals(5, s.inv.get(10).count());
        assertTrue(s.hand.isEmpty());
    }

    @Test
    void foreignItemInLockedSlotIsLeftAlone() {
        Sim s = new Sim(54);
        s.top.set(7, other(1, 30));
        s.top.set(8, other(2, 64));
        s.inv.set(5, f(7, 64));
        s.inv.set(6, f(8, 64));
        s.run(v -> StoragePlanner.fishStep(v, 1, Set.of()));
        assertEquals(0, s.clicks);
        assertEquals(List.of(7, 8), StoragePlanner.foreignSlots(1, s.top));
        assertEquals(Set.of(), StoragePlanner.provenFull(1, s.top));
    }

    // ------------------------------------------------ [salah-slot]

    @Test
    void misplacedFishMovesToItsOwnSlotAndFreesTheOwner() {
        Sim s = new Sim(54);
        s.top.set(7, f(8, 20)); // dua ikan saling menempati slot
        s.top.set(8, f(7, 30));
        s.top.set(9, f(60, 5)); // milik PV 2
        s.inv.set(5, f(9, 12));
        assertEquals(new Step.Done(false), s.run(v -> StoragePlanner.fishStep(v, 1, Set.of())));
        assertEquals(f(7, 30), s.top.get(7));
        assertEquals(f(8, 20), s.top.get(8));
        assertEquals(f(9, 12), s.top.get(9));
        assertEquals(5, totalsOf(s.inv).get(60));
        assertEquals(List.of(), StoragePlanner.foreignSlots(1, s.top));
    }

    @Test
    void misplacedFishStaysWithoutRoomOrWhenItsOwnSlotIsBlocked() {
        Sim s = new Sim(54);
        s.top.set(7, f(60, 5));
        assertEquals(new Step.Done(false), s.run(v -> StoragePlanner.fishStep(v, 1, Set.of(fish(60)))));
        assertEquals(0, s.clicks);
        for (int i = 3; i < 36; i++) {
            s.inv.set(i, other(1, 64)); // tinggal hotbar 2-3 yang kosong
        }
        s.run(v -> StoragePlanner.fishStep(v, 1, Set.of()));
        assertEquals(0, s.clicks);
    }

    @Test
    void unplaceableKnowsBlockedAndFullSlots() {
        List<Cell> top = new ArrayList<>(Collections.nCopies(54, Cell.EMPTY));
        top.set(1, other(1, 1));
        top.set(2, f(2, 64));
        top.set(3, f(3, 63));
        top.set(4, f(60, 64)); // salah slot: akan pergi, jadi slot 4 bukan buntu
        assertEquals(Set.of(fish(1)), StoragePlanner.unplaceable(1, top, true));
        assertEquals(Set.of(fish(1), fish(2)), StoragePlanner.unplaceable(1, top, false));
    }

    @Test
    void sameFishWithDifferentComponentsIsNotSwapped() {
        Sim s = new Sim(54);
        s.top.set(7, new Cell(Kind.FISH, fish(7), 777, 10, 64));
        s.inv.set(5, f(7, 4));
        s.run(v -> StoragePlanner.fishStep(v, 1, Set.of()));
        assertEquals(0, s.clicks);
    }

    @Test
    void smallerVaultNeverClicksOutsideItsSlots() {
        Sim s = new Sim(27);
        s.inv.set(5, f(40, 4));
        s.run(v -> StoragePlanner.fishStep(v, 1, Set.of()));
        assertEquals(0, s.clicks);
    }

    // ------------------------------------------------ pembuangan

    @Test
    void onlyProvenFullFishIsDisposed() {
        Sim s = new Sim(54);
        s.top.set(1, f(1, 64));
        s.top.set(2, f(2, 63));
        Set<String> full = StoragePlanner.provenFull(1, s.top);
        assertEquals(Set.of(fish(1)), full);
        s.openNew(36);
        s.inv.set(4, f(1, 20));
        s.inv.set(5, f(2, 20));
        s.inv.set(6, other(1, 1));
        s.inv.set(7, pellet(9));
        s.run(v -> StoragePlanner.disposalStep(v, full));
        assertTrue(s.inv.get(4).isEmpty());
        assertEquals(Map.of(1, 20), totalsOf(s.top));
        assertEquals(20, s.inv.get(5).count());
    }

    @Test
    void unexpectedItemInDisposalIsTakenBackFirst() {
        Sim s = new Sim(36);
        s.top.set(3, other(5, 2));
        s.run(v -> StoragePlanner.disposalStep(v, Set.of()));
        assertEquals(Map.of(), totalsOf(s.top));
        Sim stuck = new Sim(36);
        Collections.fill(stuck.inv, f(2, 64));
        stuck.top.set(3, other(5, 2));
        assertInstanceOf(Step.Stuck.class, stuck.run(v -> StoragePlanner.disposalStep(v, Set.of())));
    }

    @Test
    void disposalIsSkippedWhenNotAllowed() {
        List<Cell> inv = new ArrayList<>(Collections.nCopies(36, Cell.EMPTY));
        inv.set(1, pellet(64));
        inv.set(2, pellet(64));
        inv.set(9, f(1, 3));
        Set<String> full = Set.of(fish(1));
        assertEquals(1, StoragePlanner.nextVisit(inv, ROD, Set.of(), full, true, false));
        assertEquals(StoragePlanner.DISPOSAL, StoragePlanner.nextVisit(inv, ROD, Set.of(1), full, true, false));
        assertNull(StoragePlanner.nextVisit(inv, ROD, Set.of(1), full, false, false));
        assertNull(StoragePlanner.nextVisit(inv, ROD, Set.of(1), Set.of(), true, false));
    }

    // ------------------------------------------------ pellet dan barang lain

    @Test
    void pelletsFillHotbarTwoAndThreeThenVault() {
        Sim s = new Sim(54);
        s.inv.set(1, pellet(10));
        s.inv.set(2, f(3, 5)); // ikan jatuh ke slot pellet
        s.inv.set(12, pellet(64));
        s.inv.set(13, pellet(64));
        assertEquals(new Step.Done(false), s.run(StoragePlanner::pelletStep));
        assertEquals(pellet(64), s.inv.get(1));
        assertEquals(pellet(64), s.inv.get(2));
        assertEquals(Map.of(9000, 10), totalsOf(s.top));
        assertEquals(5, totalsOf(s.inv).get(3));
    }

    @Test
    void pelletsAreWithdrawnWhenHotbarIsEmpty() {
        Sim s = new Sim(54);
        s.top.set(30, pellet(64));
        s.top.set(31, pellet(40));
        s.run(StoragePlanner::pelletStep);
        assertEquals(104, s.inv.get(1).count() + s.inv.get(2).count());
        assertEquals(Map.of(), totalsOf(s.top));
    }

    @Test
    void fullPelletVaultIsReported() {
        Sim s = new Sim(54);
        Collections.fill(s.top, other(1, 64));
        s.inv.set(1, pellet(64));
        s.inv.set(2, pellet(64));
        s.inv.set(9, pellet(5));
        assertEquals(new Step.Done(true), s.run(StoragePlanner::pelletStep));
    }

    @Test
    void otherItemsGoToVaultEight() {
        Sim s = new Sim(54);
        s.inv.set(3, other(1, 5));
        s.inv.set(20, other(2, 1));
        s.inv.set(21, f(1, 5));
        s.inv.set(22, new Cell(Kind.KEEP, null, 2, 1, 1)); // Bait Bag
        assertEquals(new Step.Done(false), s.run(StoragePlanner::otherStep));
        assertEquals(2, totalsOf(s.top).size());
        assertEquals(5, s.inv.get(21).count());
        assertFalse(s.inv.get(22).isEmpty());

        Collections.fill(s.top, other(9, 64));
        s.inv.set(3, other(1, 5));
        assertEquals(new Step.Done(true), s.run(StoragePlanner::otherStep));
    }

    @Test
    void visitsVaultsInOrderAndEndsWithDisposal() {
        List<Cell> inv = new ArrayList<>(Collections.nCopies(36, Cell.EMPTY));
        inv.set(9, f(284, 1));
        inv.set(10, f(0, 1));
        inv.set(11, other(1, 1));
        Set<Integer> visited = new HashSet<>();
        List<Integer> order = new ArrayList<>();
        Integer v;
        while ((v = StoragePlanner.nextVisit(inv, ROD, visited, Set.of(fish(0)), true, false)) != null) {
            order.add(v);
            visited.add(v);
        }
        assertEquals(List.of(1, 6, 8, 7, StoragePlanner.DISPOSAL), order);
        assertEquals(List.of(1, 6, 8, StoragePlanner.DISPOSAL), orderWithEmptyPelletVault(inv));
    }

    private static List<Integer> orderWithEmptyPelletVault(List<Cell> inv) {
        Set<Integer> visited = new HashSet<>();
        List<Integer> order = new ArrayList<>();
        Integer v;
        while ((v = StoragePlanner.nextVisit(inv, ROD, visited, Set.of(fish(0)), true, true)) != null) {
            order.add(v);
            visited.add(v);
        }
        return order;
    }

    // ------------------------------------------------ uji acak

    /** 3.000 inventory acak lewat semua PV: tidak ada barang hilang, dan yang dibuang hanya ikan bertumpuk 64 di PV. */
    @Test
    void randomRunsNeverLoseAnything() {
        Random r = new Random(20261220);
        for (int round = 0; round < 3000; round++) {
            Sim s = new Sim(54);
            Map<Integer, List<Cell>> vaults = new HashMap<>();
            for (int n = 1; n <= 8; n++) {
                List<Cell> v = new ArrayList<>(Collections.nCopies(54, Cell.EMPTY));
                for (int slot = 0; slot < 54; slot++) {
                    String owner = FishCatalog.ownerOf(n, slot);
                    int roll = r.nextInt(10);
                    if (roll < 4 && owner != null) {
                        v.set(slot, f(FishCatalog.ids().indexOf(owner), r.nextBoolean() ? 64 : 1 + r.nextInt(64)));
                    } else if (roll == 9) {
                        v.set(slot, randomCell(r));
                    }
                }
                vaults.put(n, v);
            }
            for (int i = 1; i < 36; i++) {
                s.inv.set(i, r.nextInt(8) == 0 ? Cell.EMPTY : randomCell(r));
            }
            Map<Integer, Integer> before = grandTotal(s, vaults);
            Set<String> full = new HashSet<>();
            Set<Integer> visited = new HashSet<>();
            Set<String> blocked = new HashSet<>();
            int visits = 0;
            Map<Integer, Integer> disposed = Map.of();
            Integer visit;
            while ((visit = StoragePlanner.nextVisit(s.inv, ROD, visited, full, true, false)) != null) {
                visited.add(visit);
                int n = visit;
                if (n == StoragePlanner.DISPOSAL) {
                    s.openNew(36);
                    s.run(v -> StoragePlanner.disposalStep(v, full));
                    disposed = totalsOf(s.top);
                    continue;
                }
                s.top = vaults.get(n);
                full.addAll(StoragePlanner.provenFull(n, s.top));
                List<Cell> opened = List.copyOf(s.top);
                s.run(v -> {
                    Step step = n <= 6 ? StoragePlanner.fishStep(v, n, blocked)
                            : n == 7 ? StoragePlanner.pelletStep(v) : StoragePlanner.otherStep(v);
                    if (step instanceof Step.Click c && StoragePlanner.revisitAfter(v, n, c) instanceof Integer home) {
                        visited.remove(home);
                    }
                    return step;
                });
                blocked.addAll(StoragePlanner.unplaceable(n, s.top, true));
                assertTrue(s.hand.isEmpty());
                assertTrue(++visits < 400, "kunjungan tidak pernah selesai");
                for (int slot : StoragePlanner.foreignSlots(n, opened)) {
                    if (opened.get(slot).kind() != Kind.FISH) {
                        assertEquals(opened.get(slot), s.top.get(slot));
                    }
                }
            }
            for (int key : disposed.keySet()) {
                FishCatalog.Lock l = FishCatalog.lockOf(fish(key));
                assertEquals(64, vaults.get(l.vault()).get(l.slot()).count(), "dibuang padahal PV belum 64");
            }
            s.top = List.of();
            Map<Integer, Integer> after = grandTotal(s, vaults);
            disposed.forEach((k, n) -> after.merge(k, n, Integer::sum));
            assertEquals(before, after);
        }
    }

    private static Cell randomCell(Random r) {
        int n = 1 + r.nextInt(64);
        return switch (r.nextInt(8)) {
            case 0 -> pellet(n);
            case 1 -> other(r.nextInt(4), n);
            default -> f(r.nextInt(285), n);
        };
    }

    private static Map<Integer, Integer> grandTotal(Sim s, Map<Integer, List<Cell>> vaults) {
        List<Cell> kept = s.top;
        s.top = List.of();
        Map<Integer, Integer> m = s.totals();
        s.top = kept;
        vaults.values().forEach(v -> totalsOf(v).forEach((k, n) -> m.merge(k, n, Integer::sum)));
        return m;
    }

    private static Map<Integer, Integer> totalsOf(List<Cell> cells) {
        assertNotNull(cells);
        Map<Integer, Integer> m = new HashMap<>();
        for (Cell c : cells) {
            if (!c.isEmpty()) {
                m.merge(c.key(), c.count(), Integer::sum);
            }
        }
        return m;
    }
}
