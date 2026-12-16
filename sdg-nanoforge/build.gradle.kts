dependencies {
    api(project(":sdg-userdev"))
    implementation(project(":sdg-vanilla"))
    implementation("com.google.code.gson:gson:2.10.1")
}
gradlePlugin {
    plugins.create("nanoforge") {
        id = "io.github.nanoforged.sdg.nanoforge"
        implementationClass = "io.github.nanoforged.sdg.nanoforge.NanoForgePlugin"
        displayName = "SectorDevGradle NanoForge"
        description = "NanoForge CoreMod development conventions"
    }
}
