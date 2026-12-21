package id.arunika.autofish.e2e;

import com.mojang.blaze3d.platform.InputConstants;
import id.arunika.autofish.AutoFishClient;
import id.arunika.autofish.AutoFishConfig;
import id.arunika.autofish.FishCatalog;
import id.arunika.autofish.StorageRun;
import io.netty.channel.Channel;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * [uji-klien] Uji ujung ke ujung di game dev: pancingan sungguhan di kolam, server tiruan FakeVaults, dan jeda
 * jaringan 100 ms per arah. Setiap skenario menghitung semua barang di server sebelum dan sesudah, jadi barang yang
 * hilang atau berlipat selalu ketahuan. Berjalan di utas sendiri supaya langkahnya terbaca berurutan.
 */
public final class StorageE2e implements ClientModInitializer {
    private static final Logger LOG = LoggerFactory.getLogger("autofish-e2e");
    private static final int LAG_MS = 100;
    private static final Minecraft MC = Minecraft.getInstance();
    private static int pass;
    private static int fail;

    @Override
    public void onInitializeClient() {
        Thread t = new Thread(() -> {
            try {
                run();
            } catch (Throwable ex) {
                LOG.error("[e2e] FAIL berhenti karena galat", ex);
                fail++;
            }
            LOG.info("[e2e] SELESAI pass={} fail={}", pass, fail);
            onClient(() -> {
                MC.stop();
                return null;
            });
        }, "autofish-e2e");
        t.setDaemon(true);
        t.start();
    }

    private static void run() throws Exception {
        while (AutoFishClient.CONFIG == null) {
            Thread.sleep(50);
        }
        AutoFishClient.CONFIG.enabled = false; // sisa tas dari uji sebelumnya jangan memicu apa pun
        waitFor("masuk dunia", 90, () -> MC.player != null && MC.getSingleplayerServer() != null && MC.gui.screen() == null);
        cmd("difficulty peaceful");
        cmd("gamemode survival @a");
        cmd("gamerule keep_inventory true");
        cmd("fill -7 96 -3 7 100 32 stone");
        cmd("fill -5 98 2 5 100 30 water");
        cmd("fill -7 101 -3 7 106 32 air");
        cmd("tp @a 0.5 101 0.5 0 40");
        Thread.sleep(1500);
        lag();

        fullRoundWhileFishing();
        vaultRefused();
        otherVaultFull();
        clicksCancelled();
        wrongScreen();
        closedMidway();
        disposalNotEmpty();
        cancelledWhileOpening();
        outOfBait();
        checkOnly();
        buttonTidiesVaults();
    }

    // ---------------------------------------------------------------- skenario

    private static void fullRoundWhileFishing() throws Exception {
        setup("memancing sungguhan, tas penuh", () -> {
            FakeVaults.vault(1).setItem(0, fish(0, 64));
            FakeVaults.vault(1).setItem(1, fish(1, 60));
            FakeVaults.vault(3).setItem(5, other("diamond", 7)); // menempati slot ikan ke-113
            Inventory inv = inv();
            inv.setItem(1, pellet(10));
            inv.setItem(2, fish(200, 4));
            inv.setItem(3, fish(0, 20));
            inv.setItem(4, other("tripwire_hook", 2));
            inv.setItem(5, fish(1, 30));
            inv.setItem(6, fish(113, 9));
            inv.setItem(7, pellet(64));
            inv.setItem(8, pellet(64));
            inv.setItem(9, bag());
            for (int i = 10; i < 34; i++) {
                inv.setItem(i, fish(i * 7, 1 + i));
            }
        });
        enable(true);
        // Belum penuh (2 slot kosong): harus memancing seperti biasa.
        waitFor("kail pertama keluar", 20, () -> MC.player.fishing != null);
        check(StorageRun.finishedRuns() == 0 && !StorageRun.isActive(), "dengan 2 slot kosong belum menyimpan");
        Map<String, Integer> before = onServer(StorageE2e::totals);
        onServer(() -> {
            inv().setItem(34, fish(284, 3));
            return null;
        });
        before.merge("MF_FISH_SF_CARBONADO", 3, Integer::sum);
        waitFor("layar PV terbuka", 20, () -> MC.player.containerMenu != MC.player.inventoryMenu);
        shot("pv.png");
        waitRun();
        check(StorageRun.lastRunOk(), "putaran selesai tanpa masalah: " + StorageRun.lastProblem());
        conserved(before, Map.of(FishCatalog.ids().get(0), 20));
        onServer(() -> {
            for (int i = 10; i < 34; i++) {
                FishCatalog.Lock l = FishCatalog.lockOf(FishCatalog.ids().get(i * 7));
                ItemStack st = FakeVaults.vault(l.vault()).getItem(l.slot());
                if (!id(st).equals(FishCatalog.ids().get(i * 7)) || st.getCount() != 1 + i) {
                    check(false, "ikan ke-" + i * 7 + " ada di slot terkuncinya");
                }
            }
            check(FakeVaults.vault(1).getItem(1).getCount() == 64, "ikan ke-1 ditambah sampai 64");
            check(count(inv(), FishCatalog.ids().get(1)) == 26, "kelebihan ikan yang baru penuh belum dibuang di putaran ini");
            check(FakeVaults.vault(3).getItem(5).is(Items.DIAMOND), "barang lain di slot terkunci tidak dipindah");
            check(count(inv(), FishCatalog.ids().get(113)) == 9, "ikan yang slotnya ditempati tetap di tas");
            check(count(FakeVaults.vault(8), "minecraft:tripwire_hook") == 2, "kunci masuk PV 8");
            check(inv().getItem(1).getCount() == 64 && id(inv().getItem(1)).equals("MF_PELLET")
                    && id(inv().getItem(2)).equals("MF_PELLET"), "hotbar 2-3 berisi pellet");
            check(count(inv(), "MF_PELLET") + count(FakeVaults.vault(7), "MF_PELLET") == 138, "sisa pellet masuk PV 7");
            check(id(inv().getItem(0)).equals("MF_MAGIC_ROD"), "pancingan tetap di hotbar 1");
            check(count(inv(), "MF_BAIT_BAG") == 1, "Bait Bag tidak dipindah");
            // [spam-klik] satu tarikan = aus 1; klik berulang tiap tick dulu menghancurkan pancingan
            check(inv().getItem(0).getDamageValue() <= 3, "pancingan hampir tidak aus: "
                    + inv().getItem(0).getDamageValue());
            check(FakeVaults.COMMANDS.getLast().equals("disposal"), "disposal dibuka paling akhir: " + FakeVaults.COMMANDS);
            return null;
        });
        waitFor("memancing lagi sesudah menyimpan", 15, () -> MC.player.fishing != null);
        check(MC.player.containerMenu == MC.player.inventoryMenu, "tidak ada layar yang tertinggal");

        // Putaran kedua: ikan ke-1 kini terbaca 64 dari kiriman server, jadi 26 sisanya boleh dibuang.
        before = onServer(StorageE2e::totals);
        onServer(() -> {
            FakeVaults.DESTROYED.clear();
            return null;
        });
        manual(StorageRun.Mode.STORE);
        conserved(before, Map.of(FishCatalog.ids().get(1), 26));
    }

    private static void vaultRefused() throws Exception {
        standard("PV 3 tidak terbuka", () -> FakeVaults.refuseVault = 3, "did not open");
    }

    private static void otherVaultFull() throws Exception {
        standard("PV 8 penuh, judul PV tanpa nomor", () -> {
            FakeVaults.messageOnly = true;
            for (int i = 0; i < 54; i++) {
                FakeVaults.vault(8).setItem(i, other("stone", 64));
            }
        }, "PV 8 is full");
        check(onServer(() -> count(inv(), "minecraft:tripwire_hook")) == 2, "kunci tetap di tas saat PV 8 penuh");
    }

    private static void clicksCancelled() throws Exception {
        standard("server membatalkan klik di PV 1", () -> FakeVaults.cancelClicksIn = 1, "refuses");
    }

    private static void wrongScreen() throws Exception {
        standard("layar lain terbuka untuk /pv 3", () -> FakeVaults.wrongScreenFor = 3, "is not PV 3");
    }

    private static void closedMidway() throws Exception {
        standard("layar ditutup server sesudah klik pertama", () -> FakeVaults.closeAfterClicks = 1, "was closed");
    }

    private static void disposalNotEmpty() throws Exception {
        standard("disposal sudah berisi barang", () -> FakeVaults.disposalPrefilled = true, "is not disposal");
    }

    /** Tiga ikan (satu jenis sudah 64 di PV) dan satu kunci; apa pun gangguannya tidak boleh ada yang dibuang. */
    private static void standard(String name, Runnable fault, String expectedProblem) throws Exception {
        setup(name, () -> {
            FakeVaults.vault(1).setItem(0, fish(0, 64));
            inv().setItem(1, pellet(64));
            inv().setItem(2, pellet(64));
            inv().setItem(9, fish(0, 20));
            inv().setItem(10, fish(5, 8));
            inv().setItem(11, fish(120, 8));
            inv().setItem(12, other("tripwire_hook", 2));
            fault.run();
        });
        Map<String, Integer> before = onServer(StorageE2e::totals);
        manual(StorageRun.Mode.STORE);
        check(!StorageRun.lastRunOk() && StorageRun.lastProblem().contains(expectedProblem),
                "alasan tercatat: " + StorageRun.lastProblem());
        Thread.sleep(600);
        // Disposal tiruan yang sudah berisi membawa Nether Star sendiri; yang itu bukan milik pemain.
        onServer(() -> FakeVaults.DESTROYED.removeIf(s -> s.is(Items.NETHER_STAR)));
        conserved(before, Map.of());
        check(MC.player.containerMenu == MC.player.inventoryMenu
                && MC.player.containerMenu.getCarried().isEmpty(), "layar tertutup dan kursor kosong");
    }

    private static void cancelledWhileOpening() throws Exception {
        setup("dimatikan saat PV sedang dibuka", () -> {
            for (int i = 1; i < 36; i++) {
                inv().setItem(i, fish(i * 7, 64));
            }
        });
        Map<String, Integer> before = onServer(StorageE2e::totals);
        enable(true);
        waitFor("command PV terkirim", 30, () -> "storing, PV 1".equals(StorageRun.hudText()));
        enable(false);
        waitFor("putaran berhenti", 10, () -> !StorageRun.isActive());
        Thread.sleep(1500);
        check(MC.player.containerMenu == MC.player.inventoryMenu, "layar PV yang terlambat ikut ditutup");
        conserved(before, Map.of());
    }

    private static void outOfBait() throws Exception {
        setup("umpan habis, pellet diambil dari PV 7", () -> {
            FakeVaults.vault(7).setItem(20, pellet(64));
            FakeVaults.vault(7).setItem(21, pellet(64));
            FakeVaults.vault(7).setItem(22, pellet(64));
        });
        enable(true);
        waitFor("kail keluar", 20, () -> MC.player.fishing != null);
        int runs = StorageRun.finishedRuns();
        onServer(() -> {
            inv().setItem(0, rod(0));
            return null;
        });
        waitFor("putaran umpan selesai", 40, () -> StorageRun.finishedRuns() > runs);
        enable(false); // tanpa plugin asli, memuat pellet ke pancingan tidak bisa diuji di sini
        check(StorageRun.lastRunOk(), "putaran umpan berhasil: " + StorageRun.lastProblem());
        Thread.sleep(600);
        check(onServer(() -> count(FakeVaults.vault(7), "MF_PELLET")) == 64, "dua tumpuk pellet keluar dari PV 7");
    }

    private static void checkOnly() throws Exception {
        setup("pemeriksaan tanpa memindahkan", () -> {
            FakeVaults.vault(1).setItem(0, fish(0, 64));
            FakeVaults.vault(2).setItem(3, other("diamond", 5));
            inv().setItem(9, fish(0, 20));
        });
        Map<String, Integer> before = onServer(StorageE2e::totals);
        manual(StorageRun.Mode.CHECK);
        check(StorageRun.lastRunOk() && StorageRun.notes().size() == 1, "satu slot terhalang dilaporkan: " + StorageRun.notes());
        check(FakeVaults.COMMANDS.size() == 8, "kedelapan PV dibuka: " + FakeVaults.COMMANDS);
        check(onServer(() -> count(inv(), FishCatalog.ids().get(0))) == 20, "isi tas tidak berubah");
        conserved(before, Map.of());
    }

    /** [salah-slot] + [tombol-simpan] Keadaan PV 5 milik Kebat: tujuh slot dust ditempati ikan lain. */
    private static void buttonTidiesVaults() throws Exception {
        int[] wrong = {32, 75, 78, 229, 187, 192, 239};
        setup("tombol di inventory, ikan salah slot di PV 5", () -> {
            for (int i = 0; i < 7; i++) {
                FakeVaults.vault(5).setItem(i, fish(wrong[i], 10 + i));
                inv().setItem(9 + i, fish(216 + i, 5 + i));
            }
            FakeVaults.vault(5).setItem(20, other("diamond", 3));
            inv().setItem(1, pellet(64));
            inv().setItem(2, pellet(64));
        });
        Map<String, Integer> before = onServer(StorageE2e::totals);
        onClient(() -> {
            MC.gui.setScreen(new InventoryScreen(MC.player));
            return null;
        });
        Thread.sleep(600);
        AbstractWidget b = onClient(() -> Screens.getWidgets(MC.gui.screen()).stream()
                .filter(w -> w.getMessage().getString().equals("Store to PV")).findFirst().orElse(null));
        check(b != null, "tombol Store to PV ada di inventory");
        shot("tombol.png");
        int runs = StorageRun.finishedRuns();
        onClient(() -> MC.gui.screen().mouseClicked(new MouseButtonEvent(b.getX() + 5, b.getY() + 5,
                new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0)), false));
        waitFor("putaran dari tombol selesai", 90, () -> StorageRun.finishedRuns() > runs);
        Thread.sleep(600);
        check(StorageRun.lastRunOk(), "putaran dari tombol berhasil: " + StorageRun.lastProblem());
        conserved(before, Map.of());
        onServer(() -> {
            boolean home = true;
            for (int i = 0; i < 7; i++) {
                home &= inOwnSlot(wrong[i], 10 + i) && inOwnSlot(216 + i, 5 + i);
            }
            check(home, "14 ikan ada di slotnya sendiri, kunjungan: " + FakeVaults.COMMANDS);
            check(FakeVaults.vault(5).getItem(20).is(Items.DIAMOND), "barang bukan ikan tidak dipindah");
            return null;
        });
        check(MC.gui.screen() == null, "tidak ada layar yang tertinggal sesudah tombol");
    }

    private static boolean inOwnSlot(int i, int n) {
        FishCatalog.Lock l = FishCatalog.lockOf(FishCatalog.ids().get(i));
        ItemStack st = FakeVaults.vault(l.vault()).getItem(l.slot());
        return id(st).equals(FishCatalog.ids().get(i)) && st.getCount() == n;
    }

    // ---------------------------------------------------------------- pembantu

    private static void setup(String name, Runnable fill) throws Exception {
        LOG.info("[e2e] === {}", name);
        enable(false);
        waitFor("layar tertutup", 10, () -> MC.player.containerMenu == MC.player.inventoryMenu);
        onClient(() -> {
            StorageRun.reset();
            MC.player.getInventory().setSelectedSlot(0);
            return null;
        });
        onServer(() -> {
            inv().clearContent();
            FakeVaults.resetFaults();
            inv().setItem(0, rod(64));
            fill.run();
            return null;
        });
        Thread.sleep(700);
    }

    private static void enable(boolean on) {
        onClient(() -> {
            AutoFishConfig c = AutoFishClient.CONFIG;
            c.enabled = on;
            c.autoStorage = true;
            c.disposeExcessFish = true;
            c.autoRefillBait = true;
            return null;
        });
    }

    private static void manual(StorageRun.Mode mode) throws Exception {
        waitFor("layar kosong", 10, () -> !StorageRun.isActive() && MC.player.containerMenu == MC.player.inventoryMenu);
        int runs = StorageRun.finishedRuns();
        String refused = onClient(() -> StorageRun.startManual(MC.player, mode));
        check(refused == null, "putaran manual dimulai" + (refused == null ? "" : ": " + refused));
        waitFor("putaran selesai", 60, () -> StorageRun.finishedRuns() > runs);
        Thread.sleep(500);
    }

    private static void waitRun() throws Exception {
        waitFor("putaran selesai", 90, () -> !StorageRun.isActive());
        Thread.sleep(500);
    }

    /** [hitung-barang] before = isi sekarang + yang musnah, dan yang musnah persis seperti yang diharapkan. */
    private static void conserved(Map<String, Integer> before, Map<String, Integer> expectedDestroyed) {
        onServer(() -> {
            Map<String, Integer> destroyed = new TreeMap<>();
            FakeVaults.DESTROYED.forEach(s -> destroyed.merge(id(s), s.getCount(), Integer::sum));
            check(destroyed.equals(new TreeMap<>(expectedDestroyed)), "yang dibuang: " + destroyed);
            Map<String, Integer> now = totals();
            destroyed.forEach((k, n) -> now.merge(k, n, Integer::sum));
            boolean same = now.equals(before);
            check(same, "tidak ada barang hilang atau berlipat" + (same ? "" : "\n  sebelum " + before + "\n  sesudah " + now));
            return null;
        });
    }

    /** Pancingan tidak dihitung: daya tahannya berubah saat dipakai. Ikan vanilla hasil memancing juga tidak. */
    private static Map<String, Integer> totals() {
        Map<String, Integer> m = new TreeMap<>();
        List<ItemStack> all = new ArrayList<>(List.of(player().containerMenu.getCarried()));
        for (int i = 1; i < 36; i++) {
            all.add(inv().getItem(i));
        }
        FakeVaults.VAULTS.values().forEach(c -> c.forEach(all::add));
        for (ItemStack s : all) {
            if (!s.isEmpty() && (s.has(DataComponents.CUSTOM_DATA) || s.has(DataComponents.CUSTOM_NAME))) {
                m.merge(id(s), s.getCount(), Integer::sum);
            }
        }
        return m;
    }

    private static int count(Iterable<ItemStack> in, String id) {
        int n = 0;
        for (ItemStack s : in) {
            n += id(s).equals(id) ? s.getCount() : 0;
        }
        return n;
    }

    private static String id(ItemStack s) {
        CustomData d = s.get(DataComponents.CUSTOM_DATA);
        String sf = d == null ? null : d.copyTag().getCompoundOrEmpty("PublicBukkitValues")
                .getString("slimefun:slimefun_item").orElse(null);
        return sf != null ? sf : BuiltInRegistries.ITEM.getKey(s.getItem()).toString();
    }

    private static ItemStack slimefun(ItemStack s, String id, String name, Integer bait) {
        CompoundTag pdc = new CompoundTag();
        pdc.putString("slimefun:slimefun_item", id);
        if (bait != null) {
            pdc.putInt("magicfishing:bait-count", bait);
        }
        CompoundTag root = new CompoundTag();
        root.put("PublicBukkitValues", pdc);
        s.set(DataComponents.CUSTOM_DATA, CustomData.of(root));
        s.set(DataComponents.CUSTOM_NAME, Component.literal(name));
        return s;
    }

    static ItemStack fish(int i, int n) {
        String id = FishCatalog.ids().get(i);
        return slimefun(new ItemStack(Items.COD, n), id, FishCatalog.nameOf(id), null);
    }

    static ItemStack pellet(int n) {
        return slimefun(new ItemStack(Items.DYE.brown(), n), "MF_PELLET", "Fish Pellet", null);
    }

    static ItemStack rod(int bait) {
        ItemStack s = slimefun(new ItemStack(Items.FISHING_ROD), "MF_MAGIC_ROD", "Magic Fishing Rod", bait);
        return s;
    }

    static ItemStack bag() {
        return slimefun(new ItemStack(Items.PLAYER_HEAD), "MF_BAIT_BAG", "Bait Bag", null);
    }

    static ItemStack other(String id, int n) {
        ItemStack s = new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(id)), n);
        s.set(DataComponents.CUSTOM_NAME, Component.literal("Uji " + id));
        return s;
    }

    private static ServerPlayer player() {
        return MC.getSingleplayerServer().getPlayerList().getPlayers().getFirst();
    }

    private static Inventory inv() {
        return player().getInventory();
    }

    private static void cmd(String c) {
        onServer(() -> {
            MinecraftServer s = MC.getSingleplayerServer();
            s.getCommands().performPrefixedCommand(s.createCommandSourceStack(), c);
            return null;
        });
    }

    /** [jeda-jaringan] Menunda paket dua arah di pipa klien, supaya balasan server datang sesudah klik berikutnya. */
    private static void lag() throws Exception {
        Connection conn = MC.getConnection().getConnection();
        Channel ch = null;
        for (var f : Connection.class.getDeclaredFields()) {
            if (f.getType() == Channel.class) {
                f.setAccessible(true);
                ch = (Channel) f.get(conn);
            }
        }
        ch.pipeline().addFirst("lag", new ChannelDuplexHandler() {
            @Override
            public void channelRead(ChannelHandlerContext ctx, Object msg) {
                ctx.executor().schedule(() -> {
                    ctx.fireChannelRead(msg);
                    ctx.fireChannelReadComplete();
                }, LAG_MS, TimeUnit.MILLISECONDS);
            }

            @Override
            public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) {
                ctx.executor().schedule(() -> ctx.writeAndFlush(msg, promise), LAG_MS, TimeUnit.MILLISECONDS);
            }
        });
        LOG.info("[e2e] jeda jaringan {} ms per arah terpasang", LAG_MS);
    }

    private static void shot(String name) {
        onClient(() -> {
            Screenshot.grab(MC.gameDirectory, name, MC.gameRenderer.mainRenderTarget(), 1, c -> {
            });
            return null;
        });
    }

    private static <T> T onServer(Supplier<T> s) {
        return MC.getSingleplayerServer().submit(s).join();
    }

    private static <T> T onClient(Supplier<T> s) {
        return MC.submit(s).join();
    }

    private static void waitFor(String what, int seconds, BooleanSupplier ok) throws InterruptedException {
        long end = System.nanoTime() + seconds * 1_000_000_000L;
        while (!onClient(ok::getAsBoolean)) {
            if (System.nanoTime() > end) {
                shot("macet.png");
                String state = onClient(() -> "mode=" + MC.gameMode.getPlayerMode() + " pos=" + MC.player.position()
                        + " pandang=" + MC.player.getYRot() + "/" + MC.player.getXRot()
                        + " tangan=" + MC.player.getMainHandItem() + " layar=" + MC.gui.screen()
                        + " air=" + MC.level.getBlockState(new net.minecraft.core.BlockPos(0, 100, 5))
                        + " enabled=" + AutoFishClient.CONFIG.enabled + " hud=" + StorageRun.hudText()
                        + " aktif=" + StorageRun.isActive());
                Thread.sleep(1000);
                throw new IllegalStateException("habis waktu: " + what + " | " + state);
            }
            Thread.sleep(50);
        }
        LOG.info("[e2e] {}", what);
    }

    private static void check(boolean ok, String what) {
        if (ok) {
            pass++;
            LOG.info("[e2e] PASS {}", what);
        } else {
            fail++;
            LOG.error("[e2e] FAIL {}", what);
        }
    }
}
