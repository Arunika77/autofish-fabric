package id.arunika.autofish;

import id.arunika.autofish.StoragePlanner.Cell;
import id.arunika.autofish.StoragePlanner.Kind;
import id.arunika.autofish.StoragePlanner.Step;
import id.arunika.autofish.StoragePlanner.View;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * [auto-storage] Satu putaran penyimpanan: buka PV satu per satu, pilah dengan StoragePlanner, terakhir buang kelebihan
 * ikan. Semua pekerjaan berjalan di END_CLIENT_TICK; selama putaran aktif AutoFishEngine tidak memancing.
 *
 * Aturan aman: ikan hanya dibuang kalau PV-nya dibaca di putaran yang sama, isinya 64 menurut kiriman server, dan
 * tidak ada satu pun PV yang gagal dibuka atau penuh.
 */
public final class StorageRun {
    private static final Logger LOGGER = LoggerFactory.getLogger("autofish-storage");

    /** Ikan terakhir masih terbang ke pemain sesudah ditarik; tunggu sebelum menghitung isi tas. */
    private static final int CATCH_SETTLE_TICKS = 25;
    /** Jeda sesudah menutup layar sebelum command berikutnya, supaya paket tutup tidak menutup layar yang baru. */
    private static final int CLOSE_TICKS = 6;
    private static final int OPEN_TIMEOUT_TICKS = 80;
    private static final int OPEN_ATTEMPTS = 2;
    private static final int LOAD_TICKS = 5;
    private static final int IDENTIFY_TICKS = 30;
    /** Sesudah klik terakhir, tunggu koreksi server lalu periksa ulang sebelum layar ditutup. */
    private static final int SETTLE_TICKS = 12;
    private static final int MAX_CLICKS = 400;
    private static final int MAX_SAME_CLICK = 3;
    private static final int RETRY_BASE_TICKS = 20 * 30;
    private static final int RETRY_MAX_TICKS = 20 * 300;

    private enum Phase { IDLE, CLOSED, OPENING, IDENTIFY, WORK, SETTLE, ABORT }

    public enum Mode { STORE, CHECK }

    /** Jawaban untuk mesin pancing. HOLD = jangan melempar, tarik kail; BUSY = putaran sedang berjalan. */
    public enum Gate { FREE, HOLD, BUSY }

    private static Phase phase = Phase.IDLE;
    private static Mode mode = Mode.STORE;
    private static boolean manual;
    private static int wait;
    private static int attempts;
    private static boolean lateScreen;
    /** [layar-asing] true hanya sesudah layar yang terbuka terbukti PV atau disposal yang diminta. */
    private static boolean identified;
    private static int clicks;
    private static int visit;
    private static int menuId;
    private static int startSelected;
    private static int quietTicks;
    private static int retryIn;
    private static int failures;
    private static int pelletRetryIn;
    private static boolean pelletVaultEmpty;
    private static boolean mayDispose;
    private static int disposedStacks;
    private static Integer messageVault;
    private static boolean messageDisposal;
    private static String problem;
    private static String lastProblem;
    private static boolean lastRunOk;
    private static int finishedRuns;
    private static final Set<Integer> VISITED = new HashSet<>();
    private static final Set<String> PROVEN_FULL = new HashSet<>();
    /** [salah-slot] Jenis yang slot benarnya terbaca tidak bisa menerima di putaran ini. */
    private static final Set<String> UNPLACEABLE = new HashSet<>();
    private static final Map<String, Integer> SEEN_CLICKS = new HashMap<>();
    private static final List<String> NOTES = new ArrayList<>();

    private StorageRun() {
    }

    // ---------------------------------------------------------------- dipanggil dari luar

    public static boolean isActive() {
        return phase != Phase.IDLE;
    }

    /** Untuk uji klien. */
    public static int finishedRuns() {
        return finishedRuns;
    }

    public static boolean lastRunOk() {
        return lastRunOk;
    }

    public static String lastProblem() {
        return lastProblem;
    }

    public static List<String> notes() {
        return List.copyOf(NOTES);
    }

    public static void reset() {
        phase = Phase.IDLE;
        quietTicks = 0;
        retryIn = 0;
        failures = 0;
        pelletRetryIn = 0;
        lastProblem = null;
    }

    public static void onGameMessage(String text) {
        Integer v = StoragePlanner.vaultFromMessage(text);
        if (v != null) {
            messageVault = v;
        }
        messageDisposal |= StoragePlanner.isDisposalMessage(text);
    }

    /** Teks HUD, atau null kalau HUD biasa yang dipakai. */
    public static String hudText() {
        if (phase != Phase.IDLE) {
            return visit == 0 ? "storing..." : mode == Mode.CHECK ? "checking " + label(visit) : "storing, " + label(visit);
        }
        return lastProblem != null && retryIn > 0
                ? "STORAGE: " + lastProblem + " (retry " + (retryIn / 20 + 1) + "s)" : null;
    }

    /** Dipanggil command /autofish store dan /autofish check. Mengembalikan alasan kalau belum bisa mulai. */
    public static String startManual(LocalPlayer player, Mode m) {
        if (isActive()) {
            return "storage is already running";
        }
        if (player.containerMenu != player.inventoryMenu || !player.inventoryMenu.getCarried().isEmpty()) {
            return "close the open screen first";
        }
        begin(player, m, true);
        return null;
    }

    /**
     * [gerbang] Satu panggilan per tick. fishing = sesi memancing sedang berjalan, lineOut = kail masih di luar,
     * noBait = pancingan kosong dan tidak ada pellet di tas.
     */
    public static Gate tick(Minecraft client, AutoFishConfig config, LocalPlayer player, MultiPlayerGameMode gameMode,
                            boolean fishing, boolean lineOut, boolean noBait, boolean refilling) {
        if (phase != Phase.IDLE) {
            if (!manual && (!config.enabled || !config.autoStorage)) {
                abort("cancelled");
            }
            step(client, config, player, gameMode);
            return Gate.BUSY;
        }
        retryIn = Math.max(0, retryIn - 1);
        pelletRetryIn = Math.max(0, pelletRetryIn - 1);
        if (!config.enabled || !config.autoStorage || !fishing || player.isCreative() || player.isSpectator()) {
            quietTicks = 0;
            return Gate.FREE;
        }
        boolean full = StoragePlanner.freeSlots(inventory(player, new ArrayList<>())) <= config.storageFreeSlots;
        if (!full && !(noBait && pelletRetryIn == 0)) {
            quietTicks = 0;
            if (!noBait) {
                failures = 0;
                retryIn = 0;
                lastProblem = null;
            }
            return Gate.FREE;
        }
        // Tas penuh: tetap menahan pancingan selama menunggu percobaan berikutnya, supaya ikan tidak jatuh ke tanah.
        quietTicks = lineOut || refilling ? 0 : quietTicks + 1;
        if (quietTicks >= CATCH_SETTLE_TICKS && retryIn == 0
                && player.containerMenu == player.inventoryMenu
                && player.inventoryMenu.getCarried().isEmpty()
                && !(client.gui.screen() instanceof ChatScreen)) {
            begin(player, Mode.STORE, false);
            return Gate.BUSY;
        }
        return Gate.HOLD;
    }

    // ---------------------------------------------------------------- [putaran]

    private static void begin(LocalPlayer player, Mode m, boolean byHand) {
        mode = m;
        manual = byHand;
        startSelected = player.getInventory().getSelectedSlot();
        visit = 0;
        problem = null;
        mayDispose = true;
        pelletVaultEmpty = false;
        disposedStacks = 0;
        quietTicks = 0;
        VISITED.clear();
        PROVEN_FULL.clear();
        UNPLACEABLE.clear();
        NOTES.clear();
        phase = Phase.CLOSED;
        wait = 1;
        LOGGER.info("[auto-storage] start, mode={}", m);
    }

    private static void step(Minecraft client, AutoFishConfig config, LocalPlayer player, MultiPlayerGameMode gameMode) {
        if (wait > 0) {
            wait--;
        }
        boolean screenGone = player.containerMenu == player.inventoryMenu || player.containerMenu.containerId != menuId;
        switch (phase) {
            case CLOSED -> {
                if (wait == 0) {
                    openNext(config, player);
                }
            }
            case OPENING -> {
                if (player.containerMenu != player.inventoryMenu) {
                    menuId = player.containerMenu.containerId;
                    phase = Phase.IDENTIFY;
                    wait = IDENTIFY_TICKS;
                } else if (wait == 0) {
                    if (attempts < OPEN_ATTEMPTS) {
                        send(config, player);
                    } else {
                        abort(label(visit) + " did not open");
                    }
                }
            }
            case IDENTIFY -> {
                if (screenGone) {
                    abort(label(visit) + " was closed");
                } else {
                    identify(client, config, player);
                }
            }
            case WORK, SETTLE -> {
                if (screenGone) {
                    abort(label(visit) + " was closed");
                } else if (wait == 0) {
                    work(config, player, gameMode);
                }
            }
            case ABORT -> {
                // [layar-telat] Dibatalkan saat command sudah terkirim: PV-nya masih bisa terbuka, tunggu lalu tutup.
                if (lateScreen && player.containerMenu != player.inventoryMenu) {
                    lateScreen = false;
                    menuId = player.containerMenu.containerId;
                    wait = LOAD_TICKS;
                } else if (screenGone) {
                    if (!lateScreen || wait == 0) {
                        finish(player);
                    }
                } else if (wait == 0) {
                    leaveScreen(config, player, gameMode);
                }
            }
            default -> {
            }
        }
    }

    private static void openNext(AutoFishConfig config, LocalPlayer player) {
        Integer next;
        if (mode == Mode.CHECK) {
            next = VISITED.size() >= StoragePlanner.OTHER_VAULT ? null : Integer.valueOf(VISITED.size() + 1);
        } else {
            next = StoragePlanner.nextVisit(inventory(player, new ArrayList<>()), guarded(player), VISITED, PROVEN_FULL,
                    mayDispose && config.disposeExcessFish, pelletVaultEmpty);
        }
        if (next == null) {
            finish(player);
            return;
        }
        visit = next;
        VISITED.add(next);
        attempts = 0;
        identified = false;
        clicks = 0;
        SEEN_CLICKS.clear();
        send(config, player);
    }

    private static void send(AutoFishConfig config, LocalPlayer player) {
        attempts++;
        messageVault = null;
        messageDisposal = false;
        phase = Phase.OPENING;
        wait = OPEN_TIMEOUT_TICKS;
        player.connection.sendCommand(visit == StoragePlanner.DISPOSAL
                ? config.disposalCommand : config.vaultCommand + " " + visit);
    }

    /** [kenali-layar] Isi layar baru dipercaya sesudah server mengirimnya (stateId berubah dari 0). */
    private static void identify(Minecraft client, AutoFishConfig config, LocalPlayer player) {
        AbstractContainerMenu menu = player.containerMenu;
        int age = IDENTIFY_TICKS - wait;
        if (age < LOAD_TICKS || (menu.getStateId() == 0 && wait > 0)) {
            return;
        }
        String title = client.gui.screen() == null ? "" : client.gui.screen().getTitle().getString();
        View view = view(player);
        boolean known = menu instanceof ChestMenu && menu.getStateId() != 0 && (visit == StoragePlanner.DISPOSAL
                ? StoragePlanner.isDisposalScreen(title, messageDisposal, view.top())
                : StoragePlanner.isVaultScreen(title, messageVault, visit));
        if (!known) {
            if (wait == 0) {
                abort("screen \"" + title + "\" is not " + label(visit));
            }
            return;
        }
        identified = true;
        LOGGER.info("[auto-storage] {} opened: \"{}\", {} slots", label(visit), title, view.top().size());
        if (visit <= FishCatalog.FISH_VAULTS) {
            PROVEN_FULL.addAll(StoragePlanner.provenFull(visit, view.top()));
            learn(config, view);
            noteForeign(player, view);
        }
        if (mode == Mode.CHECK) {
            close(player);
            return;
        }
        phase = Phase.WORK;
    }

    private static void work(AutoFishConfig config, LocalPlayer player, MultiPlayerGameMode gameMode) {
        View view = view(player);
        Step step = visit == StoragePlanner.DISPOSAL ? StoragePlanner.disposalStep(view, PROVEN_FULL)
                : visit == StoragePlanner.PELLET_VAULT ? StoragePlanner.pelletStep(view)
                : visit == StoragePlanner.OTHER_VAULT ? StoragePlanner.otherStep(view)
                : StoragePlanner.fishStep(view, visit, UNPLACEABLE);
        switch (step) {
            case Step.Click c -> {
                // Klik yang sama pada keadaan yang sama berulang kali berarti server membatalkannya.
                int same = SEEN_CLICKS.merge(c + "|" + view, 1, Integer::sum);
                if (++clicks > MAX_CLICKS || same > MAX_SAME_CLICK) {
                    abort(label(visit) + " refuses the items");
                    return;
                }
                if (visit == StoragePlanner.DISPOSAL && !c.top()) {
                    disposedStacks++;
                }
                Integer home = StoragePlanner.revisitAfter(view, visit, c);
                if (home != null) {
                    VISITED.remove(home); // [salah-slot] PV asal ikan ini mungkin sudah lewat: buka lagi
                }
                click(player, gameMode, c);
                phase = Phase.WORK;
                wait = config.storageClickDelay;
            }
            case Step.Done(boolean full) -> {
                if (phase == Phase.WORK) {
                    phase = Phase.SETTLE;
                    wait = SETTLE_TICKS;
                    return;
                }
                if (full) {
                    mayDispose = false; // [jangan-buang] PV penuh: tidak ada yang dibuang di putaran ini
                    problem = label(visit) + " is full";
                }
                if (visit <= FishCatalog.FISH_VAULTS) {
                    learn(config, view);
                    noteForeign(player, view); // hanya yang benar-benar tertinggal
                }
                if (visit == StoragePlanner.PELLET_VAULT) {
                    pelletVaultEmpty = view.top().stream().noneMatch(t -> t.kind() == Kind.PELLET);
                }
                close(player);
            }
            case Step.Stuck(String reason) -> abort(reason);
        }
    }

    private static void close(LocalPlayer player) {
        player.closeContainer();
        phase = Phase.CLOSED;
        wait = CLOSE_TICKS;
    }

    /** [jangan-buang] Semua kegagalan lewat sini: putaran berhenti sebelum sampai ke disposal. */
    private static void abort(String reason) {
        if (phase == Phase.ABORT) {
            return;
        }
        LOGGER.warn("[auto-storage] stop at {}: {}", label(visit), reason);
        problem = reason;
        mayDispose = false;
        lateScreen = phase == Phase.OPENING;
        phase = Phase.ABORT;
        wait = lateScreen ? CATCH_SETTLE_TICKS : 1;
        clicks = 0;
    }

    /** Sebelum layar ditutup saat gagal: kosongkan kursor, dan di disposal tarik dulu barang yang tidak boleh dibuang. */
    private static void leaveScreen(AutoFishConfig config, LocalPlayer player, MultiPlayerGameMode gameMode) {
        // [layar-asing] Layar yang tidak dikenali (toko, disposal berisi) ditutup saja, isinya tidak pernah diklik.
        boolean ours = identified && player.containerMenu instanceof ChestMenu;
        Step step = !ours ? new Step.Done(false)
                : visit == StoragePlanner.DISPOSAL && !view(player).top().stream().allMatch(Cell::isEmpty)
                ? rescueStep(view(player)) : StoragePlanner.stowStep(view(player));
        if (step instanceof Step.Click c && ++clicks <= 80) {
            click(player, gameMode, c);
            wait = config.storageClickDelay + 2;
        } else if (step instanceof Step.Done) {
            player.closeContainer();
            finish(player);
        } else {
            // Layar sengaja dibiarkan terbuka: menutupnya bisa menghilangkan barang.
            finish(player);
        }
    }

    /** Disposal yang gagal di tengah jalan: kembalikan semua isinya, tidak ada yang jadi dibuang. */
    private static Step rescueStep(View v) {
        return v.carried().isEmpty() ? StoragePlanner.disposalStep(v, Set.of()) : StoragePlanner.stowStep(v);
    }

    private static void finish(LocalPlayer player) {
        phase = Phase.IDLE;
        finishedRuns++;
        boolean enough = StoragePlanner.freeSlots(inventory(player, new ArrayList<>()))
                > AutoFishClient.CONFIG.storageFreeSlots;
        if (problem == null && !enough && mode == Mode.STORE) {
            problem = "inventory is still full";
        }
        lastRunOk = problem == null;
        lastProblem = problem;
        // Jangan berputar terus hanya karena umpan habis: PV 7 kosong diperiksa lagi 5 menit kemudian.
        pelletRetryIn = pelletVaultEmpty ? RETRY_MAX_TICKS : 20 * 10;
        if (pelletVaultEmpty && inventory(player, new ArrayList<>()).stream().noneMatch(c -> c.kind() == Kind.PELLET)) {
            say(player, "Fish Pellets are used up and PV " + StoragePlanner.PELLET_VAULT + " has none.");
        }
        if (problem != null) {
            retryIn = Math.min(RETRY_MAX_TICKS, RETRY_BASE_TICKS << Math.min(failures, 4));
            pelletRetryIn = Math.max(pelletRetryIn, retryIn);
            failures++;
        }
        LOGGER.info("[auto-storage] finish ok={} problem={} visited={} disposedStacks={}",
                lastRunOk, problem, VISITED, disposedStacks);
        if (problem != null) {
            say(player, "Storage: " + problem + ". Nothing more is disposed this round.");
        }
        if (manual || problem != null) {
            NOTES.stream().limit(12).forEach(n -> say(player, " - " + n));
            if (NOTES.size() > 12) {
                say(player, " - and " + (NOTES.size() - 12) + " more, see latest.log");
            }
        }
        if (manual && problem == null) {
            say(player, mode == Mode.CHECK
                    ? "Vault check finished: " + PROVEN_FULL.size() + " fish types full, " + NOTES.size() + " slots in the way."
                    : "Storage finished.");
        }
    }

    /** [salah-slot] Catat slot PV ini yang tidak bisa menerima ikannya. */
    private static void learn(AutoFishConfig config, View view) {
        for (int s = 0; s < view.top().size(); s++) {
            String owner = FishCatalog.ownerOf(visit, s);
            if (owner != null) {
                UNPLACEABLE.remove(owner);
            }
        }
        UNPLACEABLE.addAll(StoragePlanner.unplaceable(visit, view.top(), mayDispose && config.disposeExcessFish));
    }

    private static void noteForeign(LocalPlayer player, View view) {
        NOTES.removeIf(n -> n.startsWith(label(visit) + " "));
        for (int s : StoragePlanner.foreignSlots(visit, view.top())) {
            String note = label(visit) + " row " + (s / 9 + 1) + " column " + (s % 9 + 1) + " is for "
                    + FishCatalog.nameOf(FishCatalog.ownerOf(visit, s)) + " but holds "
                    + player.containerMenu.slots.get(s).getItem().getHoverName().getString();
            NOTES.add(note);
            LOGGER.info("[auto-storage] {}", note);
        }
    }

    private static String label(int v) {
        return v == 0 ? "start" : v == StoragePlanner.DISPOSAL ? "disposal" : "PV " + v;
    }

    private static void say(LocalPlayer player, String text) {
        player.sendSystemMessage(Component.literal("[AutoFish] " + text));
    }

    // ---------------------------------------------------------------- [baca-layar]

    /** [jaga] Hotbar 1 dan slot yang dipegang (sekarang dan saat putaran mulai) tidak pernah diklik. */
    private static Set<Integer> guarded(LocalPlayer player) {
        return Set.copyOf(new HashSet<>(List.of(0, startSelected, player.getInventory().getSelectedSlot())));
    }

    private static View view(LocalPlayer player) {
        AbstractContainerMenu menu = player.containerMenu;
        List<ItemStack> keys = new ArrayList<>();
        List<Cell> top = new ArrayList<>();
        for (int i = 0; i < menu.slots.size() - 36; i++) {
            top.add(cell(menu.slots.get(i).getItem(), keys));
        }
        return new View(top, inventory(player, keys), cell(menu.getCarried(), keys), guarded(player));
    }

    private static List<Cell> inventory(LocalPlayer player, List<ItemStack> keys) {
        List<Cell> out = new ArrayList<>(36);
        for (int i = 0; i < 36; i++) {
            out.add(cell(player.getInventory().getItem(i), keys));
        }
        return out;
    }

    private static Cell cell(ItemStack st, List<ItemStack> keys) {
        if (st.isEmpty()) {
            return Cell.EMPTY;
        }
        int key = 0;
        while (key < keys.size() && !ItemStack.isSameItemSameComponents(keys.get(key), st)) {
            key++;
        }
        if (key == keys.size()) {
            keys.add(st);
        }
        Kind kind = MagicRodInspector.storageKind(st);
        return new Cell(kind, kind == Kind.FISH ? MagicRodInspector.slimefunId(st) : null, key,
                st.getCount(), st.getMaxStackSize());
    }

    private static void click(LocalPlayer player, MultiPlayerGameMode gameMode, Step.Click c) {
        AbstractContainerMenu menu = player.containerMenu;
        int top = menu.slots.size() - 36;
        // Urutan slot layar peti: isi peti, lalu tas (9-35), lalu hotbar (0-8).
        int slot = c.top() ? c.index() : c.index() < 9 ? top + 27 + c.index() : top + c.index() - 9;
        gameMode.handleContainerInput(menu.containerId, slot, 0,
                c.quick() ? ContainerInput.QUICK_MOVE : ContainerInput.PICKUP, player);
    }
}
