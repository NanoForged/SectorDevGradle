package example;

import io.github.nanoforged.fml.api.Identifier;
import io.github.nanoforged.fml.api.spi.coremod.IFluxCorePlugin;
import java.util.List;

public final class ExampleCorePlugin implements IFluxCorePlugin {
    @Override public Identifier id() { return Identifier.of("example", "coremod"); }
    @Override public List<String> transformers() { return List.of(); }
    @Override public List<String> mixinConfigs() { return List.of("example.mixins.json"); }
}
