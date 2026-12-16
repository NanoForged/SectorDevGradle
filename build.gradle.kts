plugins { base }

val publicationGroup = providers.gradleProperty("publicationGroup").orElse("io.github.nanoforged")
val publicationVersion = providers.gradleProperty("publicationVersion").orElse("0.1.0-SNAPSHOT")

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
