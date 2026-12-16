import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.tasks.Classpath
import org.gradle.process.CommandLineArgumentProvider

abstract class MixinTestArguments : CommandLineArgumentProvider {
    @get:Classpath
    abstract val classpath: ConfigurableFileCollection

    override fun asArguments(): Iterable<String> =
        listOf("-Dsdg.test.mixinClasspath=${classpath.asPath}")
}

repositories { maven("https://maven.fabricmc.net/") }
val mixinTestProcessor by configurations.creating {
    isCanBeConsumed = false
}
dependencies {
    api(project(":sdg-core"))
    implementation("net.fabricmc:tiny-remapper:0.14.0")
    implementation("net.fabricmc:mapping-io:0.8.0")
    implementation("org.ow2.asm:asm:9.10.1")
    implementation("org.ow2.asm:asm-commons:9.10.1")
    implementation("org.ow2.asm:asm-tree:9.10.1")
    implementation("org.ow2.asm:asm-util:9.10.1")
    mixinTestProcessor("net.fabricmc:sponge-mixin:0.17.4+mixin.0.8.7")
}
tasks.withType<Test>().configureEach {
    jvmArgumentProviders.add(objects.newInstance<MixinTestArguments>().apply {
        classpath.from(mixinTestProcessor)
    })
}
gradlePlugin {
    plugins.create("userdev") {
        id = "io.github.nanoforged.sdg.userdev"
        implementationClass = "io.github.nanoforged.sdg.userdev.UserdevPlugin"
        displayName = "SectorDevGradle Userdev"
        description = "Access transformers, Mixin refmaps and explicit reobfuscation"
    }
}
