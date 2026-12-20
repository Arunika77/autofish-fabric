package id.arunika.autofish;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.KeyMapping;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.lwjgl.glfw.GLFW;

/**
 * Client entrypoint for Auto Fishing (Fabric 26.2).
 */
public final class AutoFishClient implements ClientModInitializer {
    public static final String MOD_ID = "autofish";

    public static AutoFishConfig CONFIG;
    public static KeyMapping.Category KEY_CATEGORY;
    public static KeyMapping TOGGLE_KEY;
    public static KeyMapping OPEN_CONFIG_KEY;

    @Override
    public void onInitializeClient() {
        CONFIG = AutoFishConfig.loadDefault();

        KEY_CATEGORY = KeyMapping.Category.register(
                Identifier.fromNamespaceAndPath(MOD_ID, "category"));

        TOGGLE_KEY = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.autofish.toggle",
                InputConstants.Type.KEYSYM,
                GLFW.GLFW_KEY_K,
                KEY_CATEGORY
        ));

        OPEN_CONFIG_KEY = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.autofish.config",
                InputConstants.Type.KEYSYM,
                InputConstants.UNKNOWN.getValue(),
                KEY_CATEGORY
        ));

        // [perintah] /autofish store = simpan sekarang, /autofish check = periksa isi PV tanpa memindahkan apa pun
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, ctx) -> dispatcher.register(
                ClientCommands.literal("autofish")
                        .then(ClientCommands.literal("store")
                                .executes(c -> storage(c.getSource(), StorageRun.Mode.STORE)))
                        .then(ClientCommands.literal("check")
                                .executes(c -> storage(c.getSource(), StorageRun.Mode.CHECK)))));

        InventoryButton.register();
        ClientTickEvents.END_CLIENT_TICK.register(AutoFishEngine::onEndClientTick);
        ClientReceiveMessageEvents.GAME.register(AutoFishEngine::onGameMessage);
        HudElementRegistry.addLast(
                Identifier.fromNamespaceAndPath(MOD_ID, "hud"),
                AutoFishEngine::renderHud
        );
    }

    private static int storage(FabricClientCommandSource source, StorageRun.Mode mode) {
        String refused = StorageRun.startManual(source.getPlayer(), mode);
        if (refused != null) {
            source.sendError(Component.literal("[AutoFish] " + refused));
            return 0;
        }
        return 1;
    }
}
