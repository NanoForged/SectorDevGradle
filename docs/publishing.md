# NanoForged Maven 发布与消费

当前 Preview 使用 `0.1.0-SNAPSHOT`。发布脚本读取每个 Maven publication 的最终版本，带 `-SNAPSHOT` 后缀的工件进入 `https://maven.c0d3.top/snapshots/`，其他版本进入 `https://maven.c0d3.top/releases/`。MDK 按版本选择仓库，Gradle 根据 `maven-metadata.xml` 解析时间戳快照。

## Preview 坐标

| 用途 | group | artifactId | 版本 |
| --- | --- | --- | --- |
| SDG 插件实现 | `io.github.nanoforged` | `sdg-core`、`sdg-vanilla`、`sdg-userdev`、`sdg-nanoforge` | `0.1.0-SNAPSHOT` |
| 引擎与反编译插件 | `io.github.nanoforged` | `nanoform-runtime`、`vineflower-sourcefix` | `0.1.0-SNAPSHOT` |
| 翻译工具和运行库 | `io.github.nanoforged` | `i18nhook-tools`、`i18nhook-runtime` | `0.1.0-SNAPSHOT` |
| 加载器 | `io.github.nanoforged.fml` | `FluxModLoader`、`flux-api`、`flux-coremod-compat` | `0.1.0-SNAPSHOT` |
| RC8 配方 | `io.github.nanoforged` | `starsector-nanoform` | `0.98a-RC8-windows-0.1.0-SNAPSHOT` |
| 平台 | `io.github.nanoforged.nanoforge` | `NanoForge` | `0.1.0-SNAPSHOT` |

`sdg-core` 附带 `vanilla-mdk@zip` 和 `coremod-mdk@zip`。`NanoForge` 附带 `mixins`、`userdev@zip` 和按需生成的 `patches`。配方 ZIP 的额外游戏库和工具依赖由 `.module` 中的能力声明。Gradle 解析 `io.github.nanoforged.sdg` 及其 `.game`、`.vanilla`、`.userdev`、`.nanoforge` 五个插件标记，前两个都指向 `sdg-core`。

## 依赖发布顺序

1. 构建 `NanoFormRuntime`、`FluxModLoader`、`I18nHook`。三个 Flux 工件应使用同一版本。
2. `NanoForm` 将 `sourcefixArtifact` 写进生成的配方 ZIP 和工具能力。配方版本由游戏版本、平台、可选变体和 `recipe.properties` 中的 `revision` 组成。
3. `NanoForge` 解析 `fluxModLoaderArtifact` 和同版本的兼容层，将 `nanoFormRuntimeArtifact`、`nanoFormRecipeArtifact` 写入 userdev。启用翻译时还要固定 Hook 工具、运行库源码和提取基线。
4. `SectorDevGradle` 可独立构建。向 Mod 作者提供 MDK 时，先确认该平台的 userdev 和依赖可解析。

各工程的默认值对应上表。更换版本时同步更新消费方的完整坐标。`-PpublicationVersion` 覆盖当前构建的版本，NanoForm 的该参数需要完整配方版本。多个配方共享 `starsector-nanoform` 时，分别修改配方的 `revision` 可以保留各自的游戏版本前缀。

## 发布到自建 Maven

六个仓库共用 [Gradle 发布脚本](../tools/nanoforged-maven.init.gradle)。发布账号需要对相应仓库的 `io/github/nanoforged/` 子树有写权限，包含插件 marker、工件、校验文件和元数据。凭据由用户级 Gradle 属性 `nanoForgedUsername`、`nanoForgedPassword` 提供，也可用 CI 的 `ORG_GRADLE_PROJECT_nanoForgedUsername` 和 `ORG_GRADLE_PROJECT_nanoForgedPassword` 环境变量。

在工作区根目录使用 JDK 21 调用各自的 wrapper。下面的命令按依赖顺序上传当前配置的版本。单独更新某个工程时可以只执行该工程对应的命令。

```powershell
$publishScript = (Resolve-Path 'SectorDevGradle/tools/nanoforged-maven.init.gradle').Path
foreach ($repo in 'NanoFormRuntime', 'FluxModLoader', 'I18nHook', 'NanoForm', 'NanoForge', 'SectorDevGradle') {
    & ".\$repo\gradlew.bat" -p $repo -I $publishScript publishAllPublicationsToNanoForgedRepository
    if ($LASTEXITCODE -ne 0) { throw "$repo 发布失败" }
}
```

`-PnanoForgedStagingRoot=<本地目录>` 将目标切换为本地文件仓库，并保留 `snapshots/` 和 `releases/` 分流。需要连同下游消费一起检查时，使用[本地发布验收](#本地发布验收)。

## JitPack 兼容坐标

各仓库的 `jitpack.yml` 保留独立构建入口。SDG 与 I18nHook 使用 JDK 17，其他四个仓库使用 JDK 21。构建读取 `JITPACK`、`GROUP`、`ARTIFACT` 和 `VERSION`。

表中的 `ref` 代表该仓库实际发布的标签或提交，不表示这些版本已在线存在。

| 仓库 | JitPack GAV |
| --- | --- |
| SectorDevGradle | `com.github.NanoForged.SectorDevGradle:sdg-core:ref` 及 sdg-vanilla、sdg-userdev、sdg-nanoforge |
| NanoFormRuntime | `com.github.NanoForged.NanoFormRuntime:nanoform-runtime:ref` |
| NanoFormRuntime 插件 | `com.github.NanoForged.NanoFormRuntime:vineflower-sourcefix:ref` |
| Flux 核心 | `com.github.NanoForged.FluxModLoader:FluxModLoader:ref` |
| Flux 公共接口 | `com.github.NanoForged.FluxModLoader:flux-api:ref` |
| Flux CoreMod 兼容层 | `com.github.NanoForged.FluxModLoader:flux-coremod-compat:ref` |
| NanoForge | `com.github.NanoForged:NanoForge:ref` |
| NanoForge userdev | `com.github.NanoForged:NanoForge:ref:userdev@zip` |
| NanoForm RC8 配方 | `com.github.NanoForged.NanoForm:0.98a-RC8-windows-en-base:ref@zip` |
| I18nHook tools | `com.github.NanoForged.I18nHook:tools:ref` |
| I18nHook runtime | `com.github.NanoForged.I18nHook:runtime:ref`，另附 `:sources` |

Flux 的三个模块共用一个 group 和 ref。NanoForge 的 `fluxModLoaderArtifact` 填入核心坐标，平台根据该坐标引入同版本的兼容层。升级旧单模块配置时要同步更新 group。NanoForge 自身按单模块发布。NanoForm 在 JitPack 模式下使用配方子项目名作 artifactId，整个仓库共用构建 ref。普通 Maven 发布使用 `starsector-nanoform` 和按游戏版本组成的 version。

MDK 可通过下列 classifier 获取：

```text
com.github.NanoForged.SectorDevGradle:sdg-core:ref:vanilla-mdk@zip
com.github.NanoForged.SectorDevGradle:sdg-core:ref:coremod-mdk@zip
```

MDK ZIP 同时生成到 `build/distributions/`。其中的 `sdgVersion` 在生成时替换为本次发布版本。源码目录里的 SNAPSHOT 用于维护者本地开发，不能据此假定线上已经存在同名发行。

JitPack 模式下，在下游仓库的 `gradle.properties` 中锁定实际发布 ref 对应的完整 GAV。

| 下游仓库 | 必须锁定的属性 |
| --- | --- |
| NanoForm | `sourcefixArtifact` |
| NanoForge | `fluxModLoaderArtifact`、`nanoFormRuntimeArtifact`、`nanoFormRecipeArtifact`（含 @zip） |

## 消费插件和 MDK

两套 MDK 默认使用自建 Maven。`sdgUseJitPack=true` 时，`pluginManagement` 将 SDG 插件 ID 映射为 JitPack 实现模块。JitPack 构建生成的 MDK 自动启用这个选项。

CoreMod 工程通过 `sdgNanoForgeArtifact` 或 `starsector.nanoforge.artifact` 选择平台版本。维护者可以覆盖以下坐标。

| 消费端 Gradle 属性 | 用途 |
| --- | --- |
| `sdgRuntimeArtifact` | 映射、通用转换器、注入和 AT 共用的 NanoFormRuntime |
| `sdgNanoForgeArtifact` | 游戏编译和运行所用 NanoForge；mixins 使用同一 GAV 的 mixins classifier |
| `sdgRecipeArtifact` | 配方 ZIP 的完整坐标，包含 @zip |

这些属性是 DSL convention，可通过 `starsector.runtimeArtifact`、`nanoforge.artifact` 和 `mappings.recipeArtifact` 进一步覆盖。它们互相独立，允许引擎、loader 和配方分别发布修订。

普通 Mod 只需要选定真实 `sdgVersion`，使用 vanilla MDK。`build` 获取 API 和源码并打包，`runGame` 再获取运行文件。资源 Mod 可以移除 Java 插件、示例 Java 源码和 modPlugin。

CoreMod 根据选定 NanoForge 的 userdev 自动确定 NanoFormRuntime 和配方。它需要 Java 21 执行合成和 Java 17 运行游戏，平台包必须与游戏版本和当前系统平台一致。`runGame` 使用同一合成结果。NanoForge 模式要求 spec 2 userdev；独立工作区使用 core/userdev 插件。

## 平台自带 I18nHook

启用 Hook 的 NanoForge 发行由平台维护者锁定下列属性：

```properties
nanoForgeI18nEnabled=true
i18nHookToolArtifact=io.github.nanoforged:i18nhook-tools:0.1.0-SNAPSHOT
i18nHookRuntimeSourcesArtifact=io.github.nanoforged:i18nhook-runtime:0.1.0-SNAPSHOT:sources
nanoForgeI18nProject=config/i18n/<game-and-mappings-revision>
```

`nanoForgeI18nProject` 必须是与该配方 namedJar 对应的提取基线。公开源码构建应包含它的 `project.json` 和 `sources/`；发布任务不下载游戏或隐式读取相邻 I18nHook。译文与工作台状态不装入 userdev ZIP。没有固定 Hook 版本与基线时，默认发布关闭 Hook 的平台。

消费这类平台的 Mod 无需另填工具与 Runtime 源码，只需选择 NanoForge。语言包独立配置：

```groovy
starsector {
    nanoforge.artifact = 'io.github.nanoforged.nanoforge:NanoForge:0.1.0-SNAPSHOT'
    runs.game.systemProperties.put('nanoforge.i18n.languagePack', file('localization/zh-CN.msgpack').absolutePath)
}
```

安装阶段只调用转换器、把 Runtime 源码编入游戏，并把原始 MessagePack 库放入编译和运行 classpath。安装不加载翻译数据，没有配置翻译加载时保持原文。上例的 system property 是 NanoForge bootstrap 提供的可选加载入口；其他 bootstrap 可以自行调用 Runtime。不要额外加入 shaded runtime JAR。独立宿主安装可使用 shaded runtime；其 POM 不再传递未重定位 MessagePack 或第二份 Runtime。

平台维护的显式覆盖入口为 `i18n { enabled; toolArtifact; runtimeSourcesArtifact; runtimeLibraries; projectDirectory; namespace }`。从头建立基线时启用映射并配置配方，运行 `prepareStarsectorNamed`、`extractStarsectorI18n`。提取拒绝覆盖已有工程。既有平台基线位于受管 build 目录；需要人工维护时应使用独立的 `projectDirectory`。

维护者可显式设置：

| 属性 | 用途 |
| --- | --- |
| `sdgComposite` | 使用指定 SDG checkout |
| `sdgUseMavenLocal=true` | 使用维护者本地发布的插件与依赖 |
| `sdgPluginRepository` | 插件的额外 Maven 仓库 |
| `sdgDependencyRepository` | CoreMod 依赖的额外 Maven 仓库 |
| `starsectorLocalGame` | 已安装游戏，包含官方 API 源码 |
| `starsectorRecipe` | 本地配方覆盖 |

## NanoForge 维护工作区

默认 `build`、`publishToMavenLocal` 和 JitPack 构建生产平台、Mixin 和 userdev 工件。设置 `nanoForgePatchBundle` 可附带已验证的 `patches` classifier。

显式本地 composite 使用 `fluxModLoaderDir`、`nanoFormRuntimeDir`。消费旧的 io.github 本地发布时另加 `useMavenLocal=true`。测试仓库可通过 `dependencyRepository` 设置。

`gameWorkspace=true` 启用平台维护工作区，加载 `io.github.nanoforged.sdg.game` 和 `gradle/game-workspace.gradle`，注册 `prepareNamedGame`、`generateGameSources` 和 `synthesizeGame`。使用 `sdgComposite` 指定本地 SDG 源码，或通过 `sdgVersion` 和 `sdgPluginRepository` 选择 Maven 工件。具体输入与补丁生成流程见 NanoForge 仓库的 `docs/runtime.md`。

## 本地发布验收

`tools/verify_release.py` 将六个仓库复制到隔离源码目录。默认 `--channel maven` 使用 `0.1.0-SNAPSHOT`，并读取本地文件仓库的时间戳快照。`--version` 可覆盖本次验证版本。`--channel jitpack` 使用单独的 `local-validation` 版本模拟 JitPack。两个渠道分别使用独立的文件 Maven 仓库和重定向的 Maven local，可以复用 Gradle 第三方依赖缓存。

```powershell
python tools/verify_release.py `
  --workspace .. `
  --work-dir build/preview-check `
  --gradle /path/to/gradle `
  --java-home /path/to/jdk21
```

在 SDG 仓库根目录执行，`--gradle` 指向 Gradle 可执行文件，`--java-home` 指向 JDK 21，机器上还需提供 Java 17。每轮完整验证使用新的工作目录。分阶段重跑时复用同一目录，依次选择 `--phase bootstrap`、`downstream`、`i18n`、`consumer`。结果见 `verification.json` 和 `logs/`。

验证脚本逐项比对 11 个 Gradle 模块的坐标，并检查两个 Hook 发布包、插件标记、配方数据和 MDK 版本。vanilla MDK 使用最小 API 样例编译、打包并复用配置缓存。CoreMod MDK 对本地合成的启动类运行 `runGame`，检查 RFB、Flux 发现 SPI、AT 登记、平台初始化和示例 Mixin 的实际输出。`i18n` 阶段覆盖基线提取、源码注入、严格 AT、重编译、翻译变更的缓存复用以及两种 Runtime 的语言包加载。

如果已有 JarJar 0.4.1 的文件 Maven 镜像，`--third-party-repository` 可以指定其根目录。脚本按 `.module` 中的 SHA-256 校验 `JarJarSelector` 和 `JarJarMetadata`，并记录实际使用的摘要。
