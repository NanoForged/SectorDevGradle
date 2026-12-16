package io.github.nanoforged.sdg.userdev;

import javax.inject.Inject;
import org.gradle.api.Action;
import org.gradle.api.NamedDomainObjectContainer;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.model.ObjectFactory;
import org.gradle.api.provider.Property;

public abstract class UserdevExtension {
    private final NamedDomainObjectContainer<MixinSpec> mixin;
    @Inject public UserdevExtension(ObjectFactory objects) {
        mixin = objects.domainObjectContainer(MixinSpec.class, name -> objects.newInstance(MixinSpec.class, name));
    }
    public abstract ConfigurableFileCollection getAccessTransformers();
    public abstract RegularFileProperty getMappings();
    public abstract Property<String> getDevelopmentNamespace();
    public abstract Property<String> getProductionNamespace();
    public abstract Property<String> getMixinVersion();
    public NamedDomainObjectContainer<MixinSpec> getMixin() { return mixin; }
    public void mixin(Action<? super NamedDomainObjectContainer<MixinSpec>> action) { action.execute(mixin); }
}
