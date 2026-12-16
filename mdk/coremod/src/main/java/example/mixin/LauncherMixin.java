package example.mixin;

import com.fs.starfarer.StarfarerLauncher;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = StarfarerLauncher.class, remap = false)
public abstract class LauncherMixin {
    @Inject(method = "main", at = @At("HEAD"), remap = false)
    private static void example$launch(String[] args, CallbackInfo callback) {
        // The example AT makes this otherwise private field accessible to Java code.
        System.out.println("Example CoreMod loaded; launcher logger = " + StarfarerLauncher.logger);
    }
}
