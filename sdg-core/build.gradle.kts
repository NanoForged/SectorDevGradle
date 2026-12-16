dependencies {
    implementation("com.google.code.gson:gson:2.10.1")
    implementation("org.apache.commons:commons-compress:1.28.0")
    // Exercise the game's actual legacy serializer in the forked Java 17 run.
    testImplementation("com.thoughtworks.xstream:xstream:1.4.10")
}
gradlePlugin {
    plugins.create("starsectorGame") {
        id = "io.github.nanoforged.sdg.game"
        implementationClass = "io.github.nanoforged.sdg.StarsectorGamePlugin"
        displayName = "SectorDevGradle Game Files"
        description = "Resolve original Starsector game files from Fossic or a local installation"
    }
    plugins.create("starsector") {
        id = "io.github.nanoforged.sdg"
        implementationClass = "io.github.nanoforged.sdg.StarsectorPlugin"
        displayName = "SectorDevGradle"
        description = "Starsector dependencies, NanoForm synthesis and development runs"
    }
}
