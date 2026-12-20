package id.arunika.autofish.e2e;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * [pv-tiruan] Meniru PlayerVaults (/pv n, judul "Vault #n", pesan "Opening vault n") dan disposal EssentialsX
 * (36 slot, isinya hilang saat ditutup). Medan statis di bawah adalah gangguan yang dinyalakan oleh StorageE2e.
 */
public final class FakeVaults implements ModInitializer {
    static final Map<Integer, SimpleContainer> VAULTS = new HashMap<>();
    /** Semua yang musnah di disposal sejak skenario dimulai. */
    static final List<ItemStack> DESTROYED = new ArrayList<>();
    static final List<String> COMMANDS = new ArrayList<>();

    static volatile int refuseVault;
    static volatile int wrongScreenFor;
    static volatile int cancelClicksIn;
    static volatile int closeAfterClicks;
    static volatile boolean messageOnly;
    static volatile boolean disposalPrefilled;
    private static int clicks;

    private record Due(int[] ticks, Runnable task) {
    }

    private static final List<Due> DUE = new ArrayList<>();

    static void resetFaults() {
        refuseVault = wrongScreenFor = cancelClicksIn = closeAfterClicks = 0;
        messageOnly = disposalPrefilled = false;
        clicks = 0;
        DESTROYED.clear();
        COMMANDS.clear();
        VAULTS.clear();
    }

    static SimpleContainer vault(int n) {
        return VAULTS.computeIfAbsent(n, k -> new SimpleContainer(54));
    }

    @Override
    public void onInitialize() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            List<Due> ready = DUE.stream().filter(d -> --d.ticks()[0] <= 0).toList();
            DUE.removeAll(ready);
            ready.forEach(d -> d.task().run());
        });
        CommandRegistrationCallback.EVENT.register((d, ctx, sel) -> {
            d.register(Commands.literal("pv").then(Commands.argument("n", IntegerArgumentType.integer(1, 8)).executes(c -> {
                int n = IntegerArgumentType.getInteger(c, "n");
                ServerPlayer p = c.getSource().getPlayerOrException();
                COMMANDS.add("pv " + n);
                DUE.add(new Due(new int[]{4}, () -> openVault(p, n)));
                return 1;
            })));
            d.register(Commands.literal("disposal").executes(c -> {
                ServerPlayer p = c.getSource().getPlayerOrException();
                COMMANDS.add("disposal");
                DUE.add(new Due(new int[]{4}, () -> openDisposal(p)));
                return 1;
            }));
        });
    }

    private static void openVault(ServerPlayer p, int n) {
        if (refuseVault == n) {
            p.sendSystemMessage(Component.literal("[PlayerVaults]: You don't have permission for that!"));
            return;
        }
        if (wrongScreenFor == n) {
            p.openMenu(new SimpleMenuProvider((id, inv, pl) ->
                    new Menu(id, inv, new SimpleContainer(54), 6, n, false), Component.literal("Shop " + n)));
            return;
        }
        if (messageOnly) {
            p.sendSystemMessage(Component.literal("[PlayerVaults]: Opening vault " + n));
        }
        p.openMenu(new SimpleMenuProvider((id, inv, pl) -> new Menu(id, inv, vault(n), 6, n, false),
                Component.literal(messageOnly ? "Brankas" : "Vault #" + n)));
    }

    private static void openDisposal(ServerPlayer p) {
        SimpleContainer c = new SimpleContainer(36);
        if (disposalPrefilled) {
            c.setItem(0, StorageE2e.other("nether_star", 1));
        }
        p.sendSystemMessage(Component.literal("Opening disposal menu..."));
        p.openMenu(new SimpleMenuProvider((id, inv, pl) -> new Menu(id, inv, c, 4, 99, true),
                Component.literal("Disposal")));
    }

    private static final class Menu extends ChestMenu {
        private final int number;
        private final boolean disposal;

        Menu(int id, Inventory inv, SimpleContainer c, int rows, int number, boolean disposal) {
            super(rows == 6 ? MenuType.GENERIC_9x6 : MenuType.GENERIC_9x4, id, inv, c, rows);
            this.number = number;
            this.disposal = disposal;
        }

        @Override
        public void clicked(int slot, int button, ContainerInput input, Player player) {
            if (cancelClicksIn == number) {
                return; // seperti InventoryClickEvent yang dibatalkan: server mengirim balik isi yang benar
            }
            super.clicked(slot, button, input, player);
            if (closeAfterClicks > 0 && ++clicks == closeAfterClicks) {
                ((ServerPlayer) player).closeContainer();
            }
        }

        @Override
        public boolean stillValid(Player player) {
            return true;
        }

        @Override
        public void removed(Player player) {
            super.removed(player);
            if (disposal && !player.level().isClientSide()) {
                for (int i = 0; i < getContainer().getContainerSize(); i++) {
                    if (!getContainer().getItem(i).isEmpty()) {
                        DESTROYED.add(getContainer().removeItemNoUpdate(i));
                    }
                }
            }
        }
    }
}
