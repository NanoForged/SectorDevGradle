package io.github.nanoforged.sdg;

import javax.inject.Inject;
import org.gradle.api.Action;
import org.gradle.api.NamedDomainObjectContainer;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.model.ObjectFactory;
import org.gradle.api.provider.Property;

public abstract class StarsectorExtension {
    private final StarsectorGameExtension game;
    private final MappingsSpec mappings;
    private final NanoForgeSpec nanoforge;
    private final I18nSpec i18n;
    private final NamedDomainObjectContainer<RunSpec> runs;
    private final NamedDomainObjectContainer<BytecodeTransformSpec> transforms;
    @Inject public StarsectorExtension(StarsectorGameExtension game, ObjectFactory objects) {
        this.game = game;
        mappings = objects.newInstance(MappingsSpec.class);
        nanoforge = objects.newInstance(NanoForgeSpec.class);
        i18n = objects.newInstance(I18nSpec.class);
        runs = objects.domainObjectContainer(RunSpec.class, name -> objects.newInstance(RunSpec.class, name));
        transforms = objects.domainObjectContainer(BytecodeTransformSpec.class,
                name -> objects.newInstance(BytecodeTransformSpec.class, name));
        mappings.getEnabled().convention(false);
        nanoforge.getEnabled().convention(false);
        nanoforge.getVersion().convention("0.1.0-SNAPSHOT");
        i18n.getEnabled().convention(false);
        i18n.getNamespace().convention("starsector");
        i18n.getRuntimeLibraries().convention(java.util.List.of("org.msgpack:msgpack-core:0.9.12"));
    }
    public Property<String> getVersion() { return game.getVersion(); }
    public Property<String> getPlatform() { return game.getPlatform(); }
    public Property<String> getCatalogUrl() { return game.getCatalogUrl(); }
    public DirectoryProperty getLocalGameDirectory() { return game.getLocalGameDirectory(); }
    public DirectoryProperty getCacheDirectory() { return game.getCacheDirectory(); }
    public abstract Property<String> getRuntimeVersion();
    public abstract Property<String> getRuntimeArtifact();
    public abstract ConfigurableFileCollection getRuntimeClasspath();
    public abstract ConfigurableFileCollection getAccessTransformers();
    public abstract ConfigurableFileCollection getInjectedSources();
    public MappingsSpec getMappings() { return mappings; }
    public NanoForgeSpec getNanoforge() { return nanoforge; }
    public I18nSpec getI18n() { return i18n; }
    public NamedDomainObjectContainer<RunSpec> getRuns() { return runs; }
    public NamedDomainObjectContainer<BytecodeTransformSpec> getTransforms() { return transforms; }
    public void mappings(Action<? super MappingsSpec> action) { action.execute(mappings); }
    public void nanoforge(Action<? super NanoForgeSpec> action) { action.execute(nanoforge); }
    public void i18n(Action<? super I18nSpec> action) { action.execute(i18n); }
    public void runs(Action<? super NamedDomainObjectContainer<RunSpec>> action) { action.execute(runs); }
    public void transforms(Action<? super NamedDomainObjectContainer<BytecodeTransformSpec>> action) { action.execute(transforms); }
}
