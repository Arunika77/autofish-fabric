package id.arunika.autofish;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;

/** [mc-26.2] Bagian yang API-nya berbeda antara Minecraft 26.2 dan 26.3. */
final class McCompat {
    private McCompat() {
    }

    /** Mengayun tangan sekaligus mengirim paketnya. */
    static void swing(LocalPlayer player, InteractionHand hand) {
        player.swing(hand);
    }
}
