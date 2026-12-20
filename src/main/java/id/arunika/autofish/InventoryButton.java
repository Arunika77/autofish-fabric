package id.arunika.autofish;

import id.arunika.autofish.mixin.AbstractContainerScreenAccessor;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;

/**
 * [tombol-simpan] Tombol "Store to PV" di bawah panel inventory survival: satu putaran auto storage tanpa menunggu tas
 * penuh. Sisi atas dan samping panel sudah dipakai mod lain (kotak cari, panel resep), jadi tombolnya di bawah.
 */
public final class InventoryButton {
    private static final int WIDTH = 90;
    private static final int HEIGHT = 18;
    private static final int GAP = 3;

    private InventoryButton() {
    }

    public static void register() {
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            if (screen instanceof InventoryScreen) {
                attach(client, screen);
            }
        });
    }

    private static void attach(Minecraft client, Screen screen) {
        Button button = Button.builder(Component.translatable("autofish.inventory.store"), b -> press(client))
                .bounds(0, 0, WIDTH, HEIGHT)
                .tooltip(Tooltip.create(Component.translatable(AutoFishClient.CONFIG.disposeExcessFish
                        ? "autofish.inventory.store.tooltip.dispose" : "autofish.inventory.store.tooltip")))
                .build();
        place(screen, button);
        Screens.getWidgets(screen).add(button);
        // Panel bergeser saat recipe book dibuka atau ditutup, jadi letaknya dihitung ulang tiap tick.
        ScreenEvents.afterTick(screen).register(s -> place(s, button));
    }

    private static void place(Screen screen, Button button) {
        AbstractContainerScreenAccessor panel = (AbstractContainerScreenAccessor) screen;
        button.setPosition(panel.autofish$getLeftPos(), Math.min(screen.height - HEIGHT,
                panel.autofish$getTopPos() + panel.autofish$getImageHeight() + GAP));
    }

    private static void press(Minecraft client) {
        LocalPlayer player = client.player;
        if (player == null) {
            return;
        }
        String refused = StorageRun.startManual(player, StorageRun.Mode.STORE);
        if (refused != null) {
            player.sendSystemMessage(Component.literal("[AutoFish] " + refused));
            return;
        }
        player.closeContainer();
    }
}
