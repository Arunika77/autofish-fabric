package id.arunika.autofish;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.KeyMapping;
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

        ClientTickEvents.END_CLIENT_TICK.register(AutoFishEngine::onEndClientTick);
        ClientReceiveMessageEvents.GAME.register(AutoFishEngine::onGameMessage);
        HudElementRegistry.addLast(
                Identifier.fromNamespaceAndPath(MOD_ID, "hud"),
                AutoFishEngine::renderHud
        );
    }
}
