# Vanilla MDK

Use Java 17 or newer to run Gradle. The mod targets the configured Java 17 toolchain.

The generated archive pins `sdgVersion` to the build version. Gradle resolves the plugin marker from the NanoForged Maven repository for that version. Preview builds use `-SNAPSHOT`. Set `sdgUseJitPack=true` to use a JitPack plugin build.

```
./gradlew build
./gradlew runGame
./gradlew generateStarsectorRuns
```

`build` writes the distributable ZIP to `build/dist/`. Compilation downloads the English API and official sources from an authoritative Fossic release. `runGame` also prepares game files in the project's cache and starts an isolated `run/` installation.

Put game resources under `assets/`, preserving their paths such as `data/`, `graphics/` and `sounds/`. For a resource-only mod, remove the Java plugin, Java sources and `vanilla.modPlugin`.

Use `included 'group:library:version'` for libraries that ship with the mod, and `vanilla.dependency('other_mod', 'version')` for a dependency on another installed mod.

`generateStarsectorRuns` creates IntelliJ Gradle run configurations and `.vscode/sdg.code-workspace`. Open that workspace in VS Code. To debug, start its `SDG debug runGame` task and then attach on port 5005. IntelliJ can debug the generated Gradle run configuration.

During SDG development, add `-PsdgComposite=/path/to/SectorDevGradle`. To use an existing installation, add `-PstarsectorLocalGame=/path/to/Starsector`; it must contain the original API sources.

Use `-PsdgUseMavenLocal=true` to consume a local publication. `sdgPluginRepository` adds a custom plugin repository.
