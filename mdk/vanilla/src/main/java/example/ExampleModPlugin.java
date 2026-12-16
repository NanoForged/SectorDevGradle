package example;

import com.fs.starfarer.api.BaseModPlugin;

public final class ExampleModPlugin extends BaseModPlugin {
    @Override public void onApplicationLoad() {
        System.out.println("Example Mod loaded");
    }
}
