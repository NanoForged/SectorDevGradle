plugins { base }

val jitpack = providers.environmentVariable("JITPACK").map { it == "true" }.getOrElse(false)
val publicationGroup = providers.gradleProperty("publicationGroup").orElse(
    if (jitpack) providers.environmentVariable("GROUP").zip(providers.environmentVariable("ARTIFACT")) { group, artifact ->
        "$group.$artifact"
    } else provider { "io.github.nanoforged" }
)
val publicationVersion = providers.gradleProperty("publicationVersion").orElse(
    if (jitpack) providers.environmentVariable("VERSION") else provider { "0.1.0-SNAPSHOT" }
)

allprojects {
    group = publicationGroup.get()
    version = publicationVersion.get()

    repositories {
        mavenCentral()
        maven("https://maven.fabricmc.net/") { content { includeGroup("net.fabricmc") } }
        if (providers.gradleProperty("useMavenLocal").orNull == "true") mavenLocal()
    }
}

subprojects {
    apply(plugin = "java-gradle-plugin")
    apply(plugin = "maven-publish")
    extensions.configure<JavaPluginExtension> {
        toolchain.languageVersion.set(JavaLanguageVersion.of(17))
        withSourcesJar()
    }
    tasks.withType<JavaCompile>().configureEach {
        options.release.set(17)
        options.encoding = "UTF-8"
    }
    dependencies {
        "testImplementation"(platform("org.junit:junit-bom:5.11.4"))
        "testImplementation"("org.junit.jupiter:junit-jupiter")
        "testImplementation"(gradleTestKit())
        "testRuntimeOnly"("org.junit.platform:junit-platform-launcher")
    }
    tasks.withType<Test>().configureEach { useJUnitPlatform(); maxParallelForks = 1 }
    extensions.configure<PublishingExtension> {
        if (providers.gradleProperty("verificationRepository").isPresent) {
            repositories.maven {
                name = "verification"
                url = uri(providers.gradleProperty("verificationRepository").get())
            }
        }
    }
    tasks.withType<AbstractArchiveTask>().configureEach {
        isPreserveFileTimestamps = false
        isReproducibleFileOrder = true
    }
}

listOf("vanilla", "coremod").forEach { kind ->
    val mdkVersion = project.version.toString()
    val stage = tasks.register<Sync>("stage${kind.replaceFirstChar(Char::uppercase)}Mdk") {
        from("mdk/$kind")
        filesMatching("gradle.properties") {
            filter { line -> if (line.startsWith("sdgVersion=")) "sdgVersion=$mdkVersion" else line }
            if (jitpack) filter { line -> if (line.startsWith("sdgUseJitPack=")) "sdgUseJitPack=true" else line }
        }
        from("gradlew", "gradlew.bat")
        from("gradle/wrapper") { into("gradle/wrapper") }
        into(layout.buildDirectory.dir("mdk-templates/$kind"))
    }
    tasks.register<Zip>("${kind}MdkZip") {
        dependsOn(stage)
        from(stage)
        archiveFileName.set("sdg-$kind-mdk-${project.version}.zip")
        destinationDirectory.set(layout.buildDirectory.dir("distributions"))
        isPreserveFileTimestamps = false
        isReproducibleFileOrder = true
    }
}
tasks.assemble { dependsOn("vanillaMdkZip", "coremodMdkZip") }

project(":sdg-core").extensions.configure<PublishingExtension> {
    publications.withType<MavenPublication>().configureEach {
        if (name == "pluginMaven") {
            listOf("vanilla", "coremod").forEach { kind ->
                artifact(rootProject.tasks.named("${kind}MdkZip")) {
                    classifier = "$kind-mdk"
                    extension = "zip"
                }
            }
        }
    }
}
