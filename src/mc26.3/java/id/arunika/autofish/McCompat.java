package id.arunika.autofish;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.component.SwingAnimation;

/** [mc-26.3] Bagian yang API-nya berbeda antara Minecraft 26.2 dan 26.3. */
final class McCompat {
    private McCompat() {
    }

    /** Hanya animasi di layar sendiri; di 26.3 server yang memberi tahu pemain lain. */
    static void swing(LocalPlayer player, InteractionHand hand) {
        player.swing(hand, SwingAnimation.DEFAULT, false);
    }
}
