package id.arunika.autofish.mixin;

import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** [tombol-simpan] Letak panel inventory untuk menaruh tombol. */
@Mixin(AbstractContainerScreen.class)
public interface AbstractContainerScreenAccessor {
    @Accessor("leftPos")
    int autofish$getLeftPos();

    @Accessor("topPos")
    int autofish$getTopPos();

    @Accessor("imageHeight")
    int autofish$getImageHeight();
}
