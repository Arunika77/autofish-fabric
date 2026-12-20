package id.arunika.autofish.mixin;

import id.arunika.autofish.AutoFishEngine;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(SoundEngine.class)
public final class SoundEngineMixin {
    @Inject(method = "play", at = @At("HEAD"))
    private void autofish$onPlaySound(
            SoundInstance sound,
            CallbackInfoReturnable<SoundEngine.PlayResult> cir
    ) {
        if (sound == null || sound.isRelative()) {
            return;
        }
        AutoFishEngine.onSoundPlayed(sound.getIdentifier(), sound.getX(), sound.getY(), sound.getZ());
    }
}
