# CoreMod MDK

This example uses NanoForge, a matching NanoForm recipe, Java 21 for synthesis and Java 17 for the game. Its production namespace is `named`. The Mixin uses named targets directly, so it does not require an annotation processor or refmap.

The generated archive pins `sdgVersion`. Select the platform with `sdgNanoForgeArtifact=<published NanoForge GAV>` in `gradle.properties`, or `starsector.nanoforge.artifact` in the build script. NanoForge's matching `userdev` ZIP pins the game, recipe, synthesis engine and run template. It also owns the I18nHook tool, runtime sources and extraction baseline when that platform enables translation hooks. For the Preview build, use `io.github.nanoforged.nanoforge:NanoForge:0.1.0-SNAPSHOT` once published. The template resolves Gradle plugin markers and dependencies from the NanoForged Maven repositories. Set `sdgUseJitPack=true` for a JitPack plugin build.

For a platform with I18nHook, optionally set `starsector.runs.game.systemProperties.put('nanoforge.i18n.languagePack', file('localization/zh-CN.msgpack').absolutePath)`. Installation only instruments bytecode, injects runtime sources and adds the original MessagePack library. The bootstrap owns translation loading; an uninitialized runtime returns original text. Do not add the shaded runtime JAR to this workspace.

The SDG repository's `docs/publishing.md` lists publication order and maintainer overrides. Recipe repositories must retain Gradle `.module` metadata because the tools and libraries use capabilities. NanoForge mode requires a matching spec 2 userdev bundle. For independent workspaces use the core/userdev plugins.

```
./gradlew build
./gradlew runGame
./gradlew generateStarsectorRuns
```

The service descriptor exposes `ExampleCorePlugin` to FluxModLoader. The AT opens the launcher's private logger field; `LauncherMixin` accesses it during startup. Development compilation and execution use the same AT-transformed, recompiled game.

Install the built mod JAR under `mods/coremods/` in a matching NanoForge installation. Production must apply the packaged AT; an unmodified game does not provide that access.

For local integration, use `-PsdgComposite=/path/to/SectorDevGradle`, `-PstarsectorRecipe=/path/to/matching/recipe`, and optionally `-PstarsectorLocalGame=/path/to/Starsector`. Add `-PsdgUseMavenLocal=true` when consuming Maven local publications. `sdgPluginRepository` and `sdgDependencyRepository` add custom plugin and dependency repositories.
