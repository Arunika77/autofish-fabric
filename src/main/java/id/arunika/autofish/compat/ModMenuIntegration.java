package id.arunika.autofish.compat;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;
import id.arunika.autofish.AutoFishConfigScreen;

/**
 * Optional Mod Menu integration. Only loaded by Fabric when Mod Menu is active.
 */
public final class ModMenuIntegration implements ModMenuApi {
    @Override
    public ConfigScreenFactory<?> getModConfigScreenFactory() {
        return AutoFishConfigScreen::new;
    }
}
