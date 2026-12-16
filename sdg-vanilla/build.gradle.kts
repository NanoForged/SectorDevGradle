dependencies { api(project(":sdg-core")) }
gradlePlugin {
    plugins.create("vanilla") {
        id = "io.github.nanoforged.sdg.vanilla"
        implementationClass = "io.github.nanoforged.sdg.vanilla.VanillaPlugin"
        displayName = "SectorDevGradle Vanilla"
        description = "Starsector mod metadata, resources and distributions"
    }
}
