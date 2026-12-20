package id.arunika.autofish;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * [pilah] Logika pemilahan auto storage, tanpa kelas Minecraft supaya bisa diuji unit.
 *
 * Tiap metode *Step melihat keadaan layar SEKARANG dan memberi satu klik berikutnya. Tidak ada rencana yang disimpan,
 * jadi kalau server menolak atau mengubah sesuatu, langkah berikutnya dihitung dari keadaan yang sebenarnya.
 */
public final class StoragePlanner {
    /** PV khusus, sesuai permintaan: 1-6 ikan, 7 pellet, 8 barang lain. */
    public static final int PELLET_VAULT = 7;
    public static final int OTHER_VAULT = 8;
    /** Nomor semu untuk layar disposal di daftar kunjungan. */
    public static final int DISPOSAL = 99;
    /** Hotbar 2 dan 3 (indeks inventory 1 dan 2) untuk pellet. */
    public static final List<Integer> PELLET_SLOTS = List.of(1, 2);
    /** Satu jenis ikan dianggap penuh di PV kalau slot terkuncinya berisi sebanyak ini. */
    public static final int FULL_STACK = 64;

    private static final Pattern NUMBER = Pattern.compile("\\d+");
    private static final Pattern VAULT_WORD = Pattern.compile("\\b(vaults?|playervaults?|pv)\\b");
    private static final Pattern DISPOSAL_WORD = Pattern.compile("dispos|trash|sampah|buang");
    private static final Pattern VAULT_MESSAGE = Pattern.compile("opening vault\\s*#?\\s*(\\d+)");

    public enum Kind {
        EMPTY,
        /** Ikan yang ID Slimefun-nya ada di katalog. */
        FISH,
        PELLET,
        /** Pancingan Magic Fishing dan Bait Bag: tidak pernah dipindahkan. */
        KEEP,
        /** Semua yang lain, termasuk ikan yang tidak ada di katalog. */
        OTHER
    }

    /** Isi satu slot. key sama = kedua tumpukan benar-benar bisa digabung (komponennya sama). */
    public record Cell(Kind kind, String fishId, int key, int count, int max) {
        public static final Cell EMPTY = new Cell(Kind.EMPTY, null, -1, 0, 64);

        public boolean isEmpty() {
            return kind == Kind.EMPTY;
        }

        boolean accepts(Cell other) {
            return isEmpty() || (key == other.key && count < max);
        }
    }

    /**
     * Keadaan layar. inv memakai indeks inventory pemain: 0-8 hotbar, 9-35 isi tas.
     * guarded = indeks inv yang tidak boleh disentuh (pancingan di hotbar 1 dan slot yang sedang dipegang).
     */
    public record View(List<Cell> top, List<Cell> inv, Cell carried, Set<Integer> guarded) {
    }

    public sealed interface Step {
        /** Klik satu slot. quick = shift-klik, selain itu klik kiri. */
        record Click(boolean top, int index, boolean quick) implements Step {
        }

        /** Tidak ada lagi yang bisa dikerjakan di layar ini; full = masih ada barang yang tidak muat. */
        record Done(boolean full) implements Step {
        }

        /** Keadaan yang tidak boleh diteruskan. */
        record Stuck(String reason) implements Step {
        }
    }

    private StoragePlanner() {
    }

    // ---------------------------------------------------------------- [kenali-layar]

    /** Nomor vault dari pesan PlayerVaults "Opening vault 3", atau null. */
    public static Integer vaultFromMessage(String message) {
        Matcher m = VAULT_MESSAGE.matcher(clean(message));
        return m.find() ? Integer.valueOf(m.group(1)) : null;
    }

    public static boolean isDisposalMessage(String message) {
        return clean(message).contains("disposal menu");
    }

    /** Layar ini terbukti PV nomor n: dari pesan server kalau ada, kalau tidak dari judul seperti "Vault #3". */
    public static boolean isVaultScreen(String title, Integer messageVault, int n) {
        if (messageVault != null) {
            return messageVault == n;
        }
        String t = clean(title);
        if (!VAULT_WORD.matcher(t).find()) {
            return false;
        }
        Matcher m = NUMBER.matcher(t);
        while (m.find()) {
            if (m.group().equals(Integer.toString(n))) {
                return true;
            }
        }
        return false;
    }

    /** Layar disposal harus bernama sesuai DAN kosong; peti lain yang salah terbuka hampir pasti berisi. */
    public static boolean isDisposalScreen(String title, boolean messageSeen, List<Cell> top) {
        return (messageSeen || DISPOSAL_WORD.matcher(clean(title)).find()) && top.stream().allMatch(Cell::isEmpty);
    }

    private static String clean(String s) {
        return BaitLogic.stripLegacyCodes(s).toLowerCase(Locale.ROOT);
    }

    // ---------------------------------------------------------------- [kunjungan]

    public static int freeSlots(List<Cell> inv) {
        return (int) inv.stream().filter(Cell::isEmpty).count();
    }

    /**
     * Layar berikutnya yang perlu dibuka, atau null kalau selesai. Disposal selalu terakhir: saat itu sudah diketahui
     * apakah ada PV yang gagal atau penuh.
     */
    public static Integer nextVisit(List<Cell> inv, Set<Integer> guarded, Set<Integer> visited,
                                    Set<String> provenFull, boolean mayDispose, boolean pelletVaultEmpty) {
        for (int v = 1; v <= FishCatalog.FISH_VAULTS; v++) {
            if (!visited.contains(v) && hasFishFor(inv, guarded, v)) {
                return v;
            }
        }
        if (!visited.contains(OTHER_VAULT) && anyOf(inv, guarded, c -> c.kind() == Kind.OTHER)) {
            return OTHER_VAULT;
        }
        if (!visited.contains(PELLET_VAULT) && needsPelletVisit(inv, guarded, pelletVaultEmpty)) {
            return PELLET_VAULT;
        }
        if (mayDispose && !visited.contains(DISPOSAL)
                && anyOf(inv, guarded, c -> c.kind() == Kind.FISH && provenFull.contains(c.fishId()))) {
            return DISPOSAL;
        }
        return null;
    }

    private static boolean hasFishFor(List<Cell> inv, Set<Integer> guarded, int vault) {
        return anyOf(inv, guarded, c -> c.kind() == Kind.FISH && FishCatalog.lockOf(c.fishId()).vault() == vault);
    }

    private static boolean needsPelletVisit(List<Cell> inv, Set<Integer> guarded, boolean vaultEmpty) {
        boolean surplus = false;
        for (int i = 0; i < inv.size(); i++) {
            surplus |= !PELLET_SLOTS.contains(i) && !guarded.contains(i) && inv.get(i).kind() == Kind.PELLET;
        }
        // Slot pellet yang habis diisi ulang; tumpukan yang baru terpakai sebagian tidak perlu kunjungan sendiri.
        boolean missing = PELLET_SLOTS.stream()
                .anyMatch(i -> !guarded.contains(i) && inv.get(i).kind() != Kind.PELLET);
        return surplus || (missing && !vaultEmpty);
    }

    private static boolean anyOf(List<Cell> inv, Set<Integer> guarded, java.util.function.Predicate<Cell> test) {
        for (int i = 0; i < inv.size(); i++) {
            if (!guarded.contains(i) && test.test(inv.get(i))) {
                return true;
            }
        }
        return false;
    }

    // ---------------------------------------------------------------- [pv-ikan]

    /** Jenis ikan yang slot terkuncinya terbaca 64 di PV ini. Panggil dengan isi kiriman server, sebelum klik apa pun. */
    public static Set<String> provenFull(int vault, List<Cell> top) {
        Set<String> out = new HashSet<>();
        for (int s = 0; s < top.size(); s++) {
            String owner = FishCatalog.ownerOf(vault, s);
            Cell c = top.get(s);
            if (owner != null && c.kind() == Kind.FISH && owner.equals(c.fishId()) && c.count() >= FULL_STACK) {
                out.add(owner);
            }
        }
        return out;
    }

    /** Slot terkunci yang ditempati barang lain. Ikan katalog akan dipindah [salah-slot], barang lain dibiarkan. */
    public static List<Integer> foreignSlots(int vault, List<Cell> top) {
        List<Integer> out = new ArrayList<>();
        for (int s = 0; s < top.size(); s++) {
            String owner = FishCatalog.ownerOf(vault, s);
            if (owner != null && !top.get(s).isEmpty() && !owner.equals(top.get(s).fishId())) {
                out.add(s);
            }
        }
        return out;
    }

    /**
     * unplaceable = jenis ikan yang slot benarnya diketahui tidak bisa menerima [salah-slot]; ikan itu tidak diambil
     * dari slot yang salah, supaya tidak memenuhi tas.
     */
    public static Step fishStep(View v, int vault, Set<String> unplaceable) {
        if (!v.carried().isEmpty()) {
            return lockAccepts(v, vault, v.carried())
                    ? new Step.Click(true, FishCatalog.lockOf(v.carried().fishId()).slot(), false)
                    : stowStep(v);
        }
        for (int i = 0; i < v.inv().size(); i++) {
            if (!v.guarded().contains(i) && lockAccepts(v, vault, v.inv().get(i))) {
                return new Step.Click(false, i, false);
            }
        }
        // Isi tas sudah masuk sebisanya; sekarang satu ikan salah slot diambil, lalu tas diperiksa lagi dari awal.
        if (emptyOutside(v, PELLET_SLOTS) >= 0) {
            for (int s = 0; s < v.top().size(); s++) {
                if (misplaced(v, vault, s) && !unplaceable.contains(v.top().get(s).fishId())) {
                    return new Step.Click(true, s, false);
                }
            }
        }
        return new Step.Done(false);
    }

    // ---------------------------------------------------------------- [salah-slot]

    private static boolean misplaced(View v, int vault, int slot) {
        Cell c = v.top().get(slot);
        if (c.kind() != Kind.FISH) {
            return false;
        }
        FishCatalog.Lock lock = FishCatalog.lockOf(c.fishId());
        return (lock.vault() != vault || lock.slot() != slot) && lock.slot() < v.top().size();
    }

    /**
     * PV yang harus dikunjungi (lagi) karena klik ini mengambil ikan miliknya dari PV lain, atau null. Selalu berhenti:
     * tiap pengambilan mengurangi jumlah ikan salah slot, dan tidak ada langkah yang menambahnya.
     */
    public static Integer revisitAfter(View v, int vault, Step.Click c) {
        if (vault > FishCatalog.FISH_VAULTS || !c.top() || !v.carried().isEmpty()
                || v.top().get(c.index()).kind() != Kind.FISH) {
            return null;
        }
        int home = FishCatalog.lockOf(v.top().get(c.index()).fishId()).vault();
        return home == vault ? null : home;
    }

    /** Jenis milik PV ini yang slotnya tidak bisa menerima: ditempati barang bukan ikan, atau penuh tanpa pembuangan. */
    public static Set<String> unplaceable(int vault, List<Cell> top, boolean mayDispose) {
        Set<String> out = new HashSet<>();
        for (int s = 0; s < top.size(); s++) {
            String owner = FishCatalog.ownerOf(vault, s);
            Cell c = top.get(s);
            if (owner != null && !c.isEmpty() && (c.kind() != Kind.FISH
                    || (!mayDispose && owner.equals(c.fishId()) && c.count() >= c.max()))) {
                out.add(owner);
            }
        }
        return out;
    }

    private static boolean lockAccepts(View v, int vault, Cell c) {
        if (c.kind() != Kind.FISH) {
            return false;
        }
        FishCatalog.Lock lock = FishCatalog.lockOf(c.fishId());
        return lock.vault() == vault && lock.slot() < v.top().size() && v.top().get(lock.slot()).accepts(c);
    }

    // ---------------------------------------------------------------- [pv-lain]

    /** PV 8: shift-klik semua yang bukan ikan, pellet, atau barang yang dijaga. */
    public static Step otherStep(View v) {
        if (!v.carried().isEmpty()) {
            return stowStep(v);
        }
        boolean full = false;
        for (int i = 0; i < v.inv().size(); i++) {
            Cell c = v.inv().get(i);
            if (v.guarded().contains(i) || c.kind() != Kind.OTHER) {
                continue;
            }
            if (v.top().stream().anyMatch(t -> t.accepts(c))) {
                return new Step.Click(false, i, true);
            }
            full = true;
        }
        return new Step.Done(full);
    }

    // ---------------------------------------------------------------- [pv-pellet]

    /** PV 7: isi hotbar 2-3 dengan pellet (dari tas dulu, lalu dari PV), sisa pellet di tas masuk PV. */
    public static Step pelletStep(View v) {
        List<Integer> targets = PELLET_SLOTS.stream().filter(i -> !v.guarded().contains(i)).toList();
        Cell hand = v.carried();
        if (hand.kind() == Kind.PELLET) {
            for (int t : targets) {
                if (v.inv().get(t).accepts(hand)) {
                    return new Step.Click(false, t, false);
                }
            }
            int s = firstAccepting(v.top(), hand);
            return s >= 0 ? new Step.Click(true, s, false) : stowStep(v);
        }
        if (!hand.isEmpty()) {
            return stowStep(v);
        }

        int spare = emptyOutside(v, targets);
        for (int t : targets) {
            Cell c = v.inv().get(t);
            if (c.kind() != Kind.PELLET && !c.isEmpty()) {
                if (c.kind() != Kind.KEEP && spare >= 0 && pelletSource(v, targets, Cell.EMPTY) != null) {
                    return new Step.Click(false, t, false); // pindahkan ikan dari slot pellet ke slot kosong
                }
                continue;
            }
            if (c.isEmpty() || c.count() < c.max()) {
                Step.Click source = pelletSource(v, targets, c);
                if (source != null) {
                    return source;
                }
            }
        }

        boolean full = false;
        for (int i = 0; i < v.inv().size(); i++) {
            Cell c = v.inv().get(i);
            if (c.kind() == Kind.PELLET && !targets.contains(i) && !v.guarded().contains(i)) {
                if (firstAccepting(v.top(), c) >= 0) {
                    return new Step.Click(false, i, true);
                }
                full = true;
            }
        }
        return new Step.Done(full);
    }

    /** Pellet yang bisa masuk ke slot tujuan: dari luar hotbar 2-3 dulu, baru dari PV. */
    private static Step.Click pelletSource(View v, List<Integer> targets, Cell into) {
        for (int i = 0; i < v.inv().size(); i++) {
            Cell c = v.inv().get(i);
            if (c.kind() == Kind.PELLET && !targets.contains(i) && !v.guarded().contains(i) && into.accepts(c)) {
                return new Step.Click(false, i, false);
            }
        }
        for (int s = 0; s < v.top().size(); s++) {
            Cell c = v.top().get(s);
            if (c.kind() == Kind.PELLET && into.accepts(c)) {
                return new Step.Click(true, s, false);
            }
        }
        return null;
    }

    private static int emptyOutside(View v, List<Integer> targets) {
        for (int i = v.inv().size() - 1; i >= 0; i--) {
            if (!targets.contains(i) && !v.guarded().contains(i) && v.inv().get(i).isEmpty()) {
                return i;
            }
        }
        return -1;
    }

    // ---------------------------------------------------------------- [disposal]

    /**
     * Membuang permanen, jadi syaratnya ketat: hanya ikan katalog yang jenisnya ada di provenFull. Kalau ada barang
     * lain di layar disposal, barang itu ditarik kembali lebih dulu.
     */
    public static Step disposalStep(View v, Set<String> provenFull) {
        if (!v.carried().isEmpty()) {
            return stowStep(v);
        }
        for (int s = 0; s < v.top().size(); s++) {
            Cell c = v.top().get(s);
            if (!c.isEmpty() && !disposable(c, provenFull)) {
                return v.inv().stream().anyMatch(i -> i.accepts(c))
                        ? new Step.Click(true, s, true)
                        : new Step.Stuck("unexpected item in disposal, take it out by hand");
            }
        }
        for (int i = 0; i < v.inv().size(); i++) {
            Cell c = v.inv().get(i);
            if (!v.guarded().contains(i) && disposable(c, provenFull) && firstAccepting(v.top(), c) >= 0) {
                return new Step.Click(false, i, true);
            }
        }
        return new Step.Done(false);
    }

    private static boolean disposable(Cell c, Set<String> provenFull) {
        return c.kind() == Kind.FISH && FishCatalog.lockOf(c.fishId()) != null && provenFull.contains(c.fishId());
    }

    // ---------------------------------------------------------------- [kursor]

    /** Kembalikan barang di kursor ke tas: gabung ke tumpukan yang sama dulu, lalu slot kosong (hotbar 2-3 terakhir). */
    public static Step stowStep(View v) {
        Cell hand = v.carried();
        if (hand.isEmpty()) {
            return new Step.Done(false);
        }
        int best = -1;
        int bestScore = Integer.MAX_VALUE;
        for (int i = 0; i < v.inv().size(); i++) {
            Cell c = v.inv().get(i);
            if (v.guarded().contains(i) || !c.accepts(hand)) {
                continue;
            }
            int score = (c.isEmpty() ? 1 : 0)
                    + (PELLET_SLOTS.contains(i) && hand.kind() != Kind.PELLET ? 2 : 0);
            if (score < bestScore) {
                best = i;
                bestScore = score;
            }
        }
        return best >= 0
                ? new Step.Click(false, best, false)
                : new Step.Stuck("no inventory slot left for the item on the cursor");
    }

    private static int firstAccepting(List<Cell> cells, Cell c) {
        int empty = -1;
        for (int i = 0; i < cells.size(); i++) {
            if (cells.get(i).accepts(c)) {
                if (!cells.get(i).isEmpty()) {
                    return i;
                }
                if (empty < 0) {
                    empty = i;
                }
            }
        }
        return empty;
    }
}
