# SectorDevGradle

SDG 为 Starsector Mod 提供游戏依赖、元数据、资源打包和开发启动。默认使用 Fossic 上 `uid=3` 发布的英文 ZIP，只读取编译所需的 API 和官方源码。启动游戏、映射和 NanoForge 合成分别按需执行。

完整仓库分工、任务链、缓存、命名空间及运行期边界见 [架构报告](docs/architecture.md)。自建 Maven 快照坐标、MDK 消费、发布顺序及 JitPack 兼容设置见 [发布说明](docs/publishing.md)。

## 单独获取游戏文件

映射工具、平台维护工程和自定义构建可单独应用 `io.github.nanoforged.sdg.game`。它由 `sdg-core` 发布，提供 `starsectorGame` 和文件获取任务。Java 插件、编译依赖、源码合成和启动任务仍由调用工程选择。

```groovy
plugins {
    id 'io.github.nanoforged.sdg.game' version '0.1.0-SNAPSHOT'
}

starsectorGame {
    version = '0.98a-RC8'
    platform = 'windows'
}

tasks.register('copyMappingInputs', Sync) {
    from(starsectorGame.apiJar) { into 'api' }
    from(starsectorGame.obfuscatedJars) { into 'obf' }
    from(starsectorGame.libraries) { into 'libs' }
    into layout.buildDirectory.dir('mapping-inputs')
}
```

这些文件集合携带任务依赖。Gradle 只在请求相应输出时访问 Fossic Mod API 的 `/games` 目录和选中的 ZIP。`starsectorGame.jars` 包含以上三组原版二进制文件，`jarDirectory` 和 `runtimeDirectory` 分别提供 JAR 目录与完整运行目录。

| 任务 | 文件范围 | 典型用途 |
| --- | --- | --- |
| `acquireStarsectorApi` | API JAR 和官方源码 | 普通 Mod 编译，`prepareStarsectorApi` 进一步合并两者 |
| `acquireStarsectorJars` | 游戏内容目录顶层的二进制 JAR，排除 `*-sources.jar` | 映射、源码合成、编译参考和补丁生成 |
| `acquireStarsectorRuntime` | 完整游戏内容、资源与 native | `prepareRunGame`、`runGame` |

三个范围分别缓存到 `.gradle/starsector/<版本>/<平台>/api`、`jars`、`runtime`。`-PstarsectorLocalGame=<安装目录>` 可指定本地输入，`-PstarsectorCatalogUrl=<目录地址>` 可替换 Fossic 目录。原版 JAR 模式支持仅包含二进制文件的目录。项目使用完整 SDG 时，`starsector {}` 和 `starsectorGame {}` 共享版本、平台、目录地址与缓存设置。

从 NanoGradle 迁移时用 `apiJar` 取得原始 API，按工程实际需要把 `obfuscatedJars` 放到 `compileOnly` 或 `runtimeOnly`。普通 Mod 使用下方的 vanilla 插件即可。

## 普通 Mod

```groovy
plugins {
    id 'java'
    id 'io.github.nanoforged.sdg.vanilla' version '0.1.0-SNAPSHOT'
}

version = '1.0.0'
starsector { version = '0.98a-RC8' }
vanilla {
    id = 'example'
    name = 'Example Mod'
    author = 'Author'
    modPlugin = 'example.ExampleModPlugin'
}
```

资源默认来自 `assets/`，其中的 `data/`、`graphics/`、`sounds/` 等目录直接放入 Mod 根目录。纯资源 Mod 可以只应用 vanilla 插件，省略 Java 插件和 modPlugin。

| 命令 | 结果 |
| --- | --- |
| `./gradlew build` | 编译、生成 mod_info.json、生成 build/dist 中的 ZIP |
| `./gradlew stageMod` | 准备 build/staging/\<id\> |
| `./gradlew runGame` | 准备项目内的 run 目录并启动游戏 |
| `./gradlew runGame --debug-jvm` | 等待调试器连接 5005 端口后启动 |
| `./gradlew generateStarsectorRuns` | 生成 IntelliJ Gradle 配置和 VS Code workspace |
| `./gradlew toGame` | 将暂存产物部署到显式配置的安装位置 |

配置阶段不访问游戏 API。游戏内容暂存在 `run/game/`，存档、截图、日志和 Mod 分别位于 `run/` 下的独立目录。原版启动使用暂存后的 Mod，通过游戏加载器装载；项目 classes 目录和 included 库不加入游戏的系统 classpath。

SDG 记录自己挂载的 Mod。移除运行 Mod 或修改 `vanilla.id` 后，旧 ID 会从启用列表移除；旧目录内容仍与记录一致时才自动删除。用户修改过的目录、其他已安装 Mod 和存档会保留。升级前没有受管记录的历史目录需要手动处理一次。旧的 `run/starsector-core/` 会保留，但不会进入新的运行 classpath。

API 编译依赖使用包含官方源码的合并 JAR，便于 IDE 浏览；独立官方源码也保留在项目的 `.gradle/starsector/` 缓存中。游戏依赖放在内部配置和 compileOnly 路径，不进入 Mod 的 Maven 发布依赖。

## 库、Mod 依赖和资源

```groovy
repositories { mavenCentral() }
dependencies {
    included 'group:library:version'
    compileOnly 'group:game-provided-library:version'
}
vanilla {
    dependency('other_mod', '2.0')
    extraMetadata.put('customField', [enabled: true])
    resources {
        from('generated-assets') { into 'graphics' }
    }
    artifact(tasks.named('shadowJar')) // 使用 Shadow 时显式选择它
}
```

`included` 的传递依赖复制到 libs/ 并写入 mod_info.json.jars。依赖其他 Mod 的元数据声明不负责猜测或下载其发行包；开发运行可通过 `starsector.runs.game.mods.from(...)` 挂载已暂存的其他 Mod。

`vanilla.jarFile` 也接受带有任务依赖的文件 Provider。编译参数、toolchain、SourceSet、注解处理器和 JAR 排除规则使用标准 Gradle API。比如访问 JDK 内部 API 的项目可以选择明确的 JDK toolchain、source/target 和 compilerArgs；SDG 不强制为消费项目设置 `--release`。

## 游戏与运行设置

```groovy
starsector {
    version = '0.98a-RC8' // 精确对应 API 的 release_version
    // platform = 'windows' // 默认根据当前系统选择 windows、linux 或 macos
    // localGameDirectory = file('/path/to/Starsector')
    runs {
        game {
            javaVersion = 17
            jvmArgs = jvmArgs.get() + ['-Xss8m']
            systemProperties.put('my.property', 'value')
        }
        testGame {
            args.add('some-game-argument')
        }
    }
}
```

默认启动参数包含 RC8 和模组模板需要的模块开放与导出，供 XStream、LWJGL 等游戏库使用。扩展参数时以上面的方式保留默认列表；直接赋值会替换整份列表。`verifyBytecode=true` 会在自定义参数后追加 `-Xverify:all`，覆盖模板中关闭校验的选项。

Fossic 选择器固定要求权威发布、英文、完整 ZIP；它不从文件名推断版本。HTTP Range 通道校验响应范围和档案标识，ZIP 提取校验路径、大小和 CRC。服务器没有提供 206 响应时会明确失败。

默认 API、运行文件、NanoForm 节点缓存在项目 `.gradle/starsector/` 下。普通构建复用未变化的输入；使用 `--refresh-dependencies` 强制重新检查 Fossic 目录。同来源支持 ETag/Last-Modified 条件请求，切换 `catalogUrl` 后不会发送旧来源的校验头。`--offline` 只复用相同来源的目录和完整游戏缓存。档案修订删除的旧受管文件也会从缓存移除，避免旧运行 JAR 留在 classpath。

`localGameDirectory` 是显式覆盖，按 `starfarer.api.jar` 识别内容目录，需要保留官方 API 源码。默认部署位置与获取使用同一套布局识别：

| 本地输入 | `toGame` 默认部署位置 |
| --- | --- |
| Windows 安装根或其 `starsector-core/` | 安装根的 `mods/<id>/` |
| Linux 游戏目录，API JAR 与游戏 JAR 平铺 | 游戏目录的 `mods/<id>/` |
| macOS `.app`、包含该 app 的目录或其 `Contents/Resources/Java/` | `.app/mods/<id>/`；兼容已有的 `Java/mods/` 布局 |

macOS 默认位置依据权威 RC8 档案启动器。发现多个 app 时要求指定其中一个。自定义布局可显式设置 `vanilla.deploymentDirectory`，例如 `vanilla { deploymentDirectory = file('/path/to/mods/example') }`。本地获取不复制已安装 Mod、存档、截图和日志。运行任务根据平台选择 native 目录，并设置 Linux/macOS 所需的游戏属性。

## Userdev 与 NanoForge

`io.github.nanoforged.sdg.userdev` 提供 AT、每个 Java SourceSet 的 Mixin AP/refmap，以及 `reobfJar`。应用该插件不会自动启用映射或 NanoForge。

`io.github.nanoforged.sdg.nanoforge` 应用 Java 和 userdev，默认启用映射与 NanoForge，并将 `coremod.jarFile` 指定的 JAR 挂载到 `mods/coremods`。平台的运行依赖提供 `flux-coremod-compat`，它通过 `IFluxCorePlugin` 的 ServiceLoader 描述符发现插件。[CoreMod 示例](mdk/coremod/README.md)

NanoForge 发布同版本的 userdev ZIP，锁定游戏、平台、配方、统一引擎和运行模板。CoreMod 工程选择 NanoForge 即可，平台内部工具由 SDG 自动接线。这对应 NeoForge 发布开发工件、MDG 配置 Mod 工作区的分工。

```groovy
starsector {
    nanoforge.artifact = 'io.github.nanoforged.nanoforge:NanoForge:0.1.0-SNAPSHOT'
    // 使用带 I18nHook 的平台时，可选加载语言包：
    // runs.game.systemProperties.put('nanoforge.i18n.languagePack', file('localization/zh-CN.msgpack').absolutePath)
}
```

带 Hook 的平台 userdev 还锁定实际工具、Runtime 源码和提取基线。SDG 的安装只注入原始源码、执行转换并配置 MessagePack 编译/运行依赖。翻译包来源和加载调用由 bootstrap 决定；未加载翻译表时保持原文。无需重复安装 shaded runtime。更换译文不要求重新合成游戏。维护者的独立接线、提取任务和平台发布属性见 [发布说明](docs/publishing.md#平台自带-i18nhook)。

```groovy
starsector {
    version = '0.98a-RC8'
    mappings {
        enabled = true
        // recipeDirectory = file('/path/to/recipe') // 本地开发覆盖
        // file = layout.projectDirectory.file('custom.tiny')
    }
}
userdev {
    accessTransformers.from('src/main/resources/META-INF/accesstransformer.cfg')
    mixin {
        main {
            configs.add('example.mixins.json')
            useAnnotationProcessor = false
        }
    }
}
```

映射工作流使用配方的重编译 gameJar、sources 和 gameJarWithSources。源 AT 在重编译前应用；开发游戏使用同一个结果。AT 随 Mod JAR 分发到 META-INF/starsector/access-transformers，NanoForge 在 LaunchWrapper 变换链应用它。

不依赖 NanoForge 的转换器可直接通过通用 DSL 声明，按声明顺序执行：

```groovy
starsector.transforms {
    custom {
        tool = layout.projectDirectory.file('tools/transformer.jar')
        // 或 toolArtifact = 'group:executable-transformer:version'
        arguments = ['--input', '{input}', '--output', '{output}', '--config', '{config}']
        pathVariables.put('config', file('transform/config.json').absolutePath)
        data.from('transform/config.json')
    }
}
starsector.injectedSources.from('runtime-sources.jar')
```

`data` 列出转换器实际读取的内容，参与 Gradle 与 NFRT 缓存。工具、源码注入和 AT 均由同一个 NanoFormRuntime 处理；`prepareStarsectorNamed` 保留干净结果。I18nHook 的安装声明组合这些能力，翻译数据加载由 bootstrap 的独立配置完成。

独立映射模式的首个配方坐标为 `io.github.nanoforged:starsector-nanoform:0.98a-RC8-windows-0.1.0-SNAPSHOT@zip`，由独立 NanoForm 仓库维护和发布。NanoForge 模式优先使用其 userdev 锁定的坐标。默认 Runtime 来自 Maven，消费项目不依赖组织仓库的相邻目录。需要本地替换时，配置 mappings.recipeDirectory 和 starsector.runtimeClasspath；配方工具可通过 starsectorRuntimeTools 配置覆盖。配方的 dependencies 和 tools 能力分别提供额外游戏库与工具 classpath。NanoForge 插件要求匹配的 spec 2 userdev；独立映射和通用转换使用 core/userdev 插件。

生产命名空间默认继承开发命名空间，NanoForge 的映射工作流为 named。显式 `reobfJar` 默认将 named 转为 obf，生成独立 JAR并保留 manifest 的其他属性。任务不覆盖原始 JAR，也不会自动替换发布产物。

Mixin 默认不用 AP；跨命名空间时可配置 `useAnnotationProcessor = true`、`refmap` 和生产命名空间，并在 Mixin JSON 中声明同名 refmap。AP 会使用从 Tiny 映射生成的 SRG，生成 refmap 和额外映射。AP/refmap 模式与静态 Mixin 重映射互斥。

## 构建 SDG 和 MDK

```
./gradlew build
./gradlew publishToMavenLocal
```

根项目生成 vanillaMdkZip 和 coremodMdkZip。MDK 包含 wrapper、本次构建的插件版本和最小示例。`pluginManagement` 默认从自建 Maven 解析插件标记，`sdgUseJitPack=true` 时使用兼容坐标。维护者可用 `sdgComposite` 或 `sdgUseMavenLocal` 联调。userdev 插件依赖的 TinyRemapper 来自 Fabric Maven。两套 MDK 同时作为 sdg-core 的 vanilla-mdk/coremod-mdk ZIP classifier 发布。

配方在 NanoForm 仓库单独执行 `build publishToMavenLocal`。首次本地集成先准备 NanoFormRuntime、Flux 和所需的 I18nHook，再发布 NanoForm 和 NanoForge。使用[本地发布验收](docs/publishing.md#本地发布验收)可直接检查两套 MDK。
