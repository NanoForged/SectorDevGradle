# SDG 与 NanoForged 开发链架构

SDG 把 Mod 工程的 Gradle 配置转成编译依赖、游戏工作区和启动任务。普通 Mod 可以直接编译和打包。需要平台时，SDG 读取 NanoForge 发布的 userdev，再调用统一的 NanoFormRuntime 合成游戏。

## 仓库分工

| 仓库或模块 | 负责的内容 | 主要产物 |
| --- | --- | --- |
| SectorDevGradle | 消费端 Gradle DSL、游戏获取、编译依赖、Mod 打包和开发运行 | 四个模块、五个插件入口 |
| [nanoforge-mdk](https://github.com/NanoForged/nanoforge-mdk) | 选择 SDG 版本，打包独立示例工程与 Gradle Wrapper | Vanilla 和 CoreMod 两套 ZIP |
| NanoForm | 按游戏版本、平台、语言和变体维护构建数据 | 配方 ZIP、Gradle dependencies/tools 能力 |
| NanoFormRuntime | 配方执行图、内容缓存、工具执行、源码补丁与重编译 | Java 21 CLI 和引擎库 |
| NanoFormRuntime/vineflower-sourcefix | 可泛化的反编译输出修复 | 在官方 Vineflower 中加载的独立插件 |
| NanoForge 根工程 | 启动桥、游戏 Mod 挂载、运行期 AT、游戏 Mixin | Java 17 主 JAR、独立 mixins JAR、启动分发 |
| 独立 FluxModLoader | RFB/LaunchWrapper 启动链、服务注册、发现、验证和挂载 | `FluxModLoader`、`flux-api` 和 `flux-coremod-compat` |
| I18nHook | 字符串工程提取、字节码改写、语言包查找和加载 | Java 17 tools、独立 shaded runtime、原始 runtime sources |
| Paragon/AlphaCore | 人工命名、Enigma 插件、导出校验、稳定 intermediary 和最终 named 映射 | 权威映射与维护工具 |
| SourceSector | 映射读写、分析、Matcher 驱动的稳定名称迁移 | 映射维护 CLI |

普通 Mod 消费者只需要 SDG。启用映射时才解析配方和合成引擎；AT、源码注入和有序转换均由同一个引擎按 workspace 配置处理。Paragon 和 SourceSector 属于配方生产环节，消费一个已发布配方不需要克隆它们。

## NanoForge、模组与 SDG 的关系

Mod 工程分别选择 SDG 版本和 NanoForge 坐标。SDG 版本决定 Gradle 任务的行为，NanoForge 版本决定开发基线和运行平台。Mod 自己维护 AT、Mixin 和资源。

| 生产或消费方 | 当前责任 |
| --- | --- |
| NanoForm | 发布原版可重建基线：映射、反编译修复、配方补丁、游戏库和工具清单 |
| NanoForge | 发布平台库、mixins 与同版本 `userdev` ZIP，锁定配方、引擎、游戏版本/平台和运行模板；如平台启用 I18nHook，也锁定其工具、源码与提取基线 |
| SDG | 消费已发布的平台契约，合成编译/运行工件，应用项目自身 AT/Mixin，并准备 Mod 与启动任务 |
| 普通原版 Mod | 选择游戏版本、填写 vanilla 元数据、编写代码或资源；默认只获取原版 API 与源码 |
| NanoForge Mod/CoreMod | 选择 NanoForge 坐标，声明项目自己的代码、资源、AT/Mixin；平台内部工具由 userdev 提供 |

`sdg-nanoforge` 默认按 NanoForge GAV 的 `userdev@zip` classifier 获取配置。读取通过惰性 Provider/ValueSource 完成，应用插件或执行 `help` 不解析平台或游戏。配置缓存会跟踪开发契约的内容变化。发布包声明的游戏版本和平台必须与所用配方/工作区一致；不匹配时合成明确失败。

完整 GAV 覆盖保留给平台维护和实验；NanoForge 模式要求 spec 2 userdev。CoreMod MDK 的默认流程只要求选择 NanoForge 坐标，不再要求 Mod 作者分别填写引擎和配方版本。

## SDG 的四个模块

| 模块 | 插件 ID | 模块依赖与职责 |
| --- | --- | --- |
| sdg-core | `io.github.nanoforged.sdg.game` | `starsectorGame {}`、Fossic 目录、ZIP 按需读取、本地安装识别、原版文件集合 |
| sdg-core | `io.github.nanoforged.sdg` | 应用 `sdg.game`，提供 `starsector {}`、游戏编译依赖、配方解析、合成任务、运行模型和 IDE 配置 |
| sdg-vanilla | `io.github.nanoforged.sdg.vanilla` | 依赖 core；`vanilla {}`、元数据、资源、included 库、暂存、部署和发行 ZIP |
| sdg-userdev | `io.github.nanoforged.sdg.userdev` | 依赖 core；工作区 AT、SourceSet 级 Mixin AP/refmap、显式重混淆 |
| sdg-nanoforge | `io.github.nanoforged.sdg.nanoforge` | 依赖 userdev 和 vanilla 实现；应用 Java、启用映射和 NanoForge、挂载 CoreMod 及 NanoForge mixins JAR |

模块依赖不代表所有功能都自动开启。vanilla 不强制应用 Java，纯资源 Mod 因而不需要编译或获取游戏。userdev 本身不启用映射。NanoForge 插件才默认启用完整合成路径。

```mermaid
flowchart TD
    project["Mod 工程"] --> core["starsector DSL"]
    project --> vanilla["vanilla DSL"]
    core --> files["sdg.game"]
    files --> api["英文 API 和官方源码"]
    files -->|原版二进制 JAR| engine
    files -->|完整游戏文件| run
    api --> compile["compileOnly / IDE 源码浏览"]
    core --> mapped{"启用映射"}
    mapped --> recipe["NanoForm 配方及工具能力"]
    recipe --> engine["NanoFormRuntime"]
    core --> workspace["workspace：转换 / 注入 / AT"]
    workspace --> engine
    engine --> game["重建游戏、源码和合并工件"]
    game --> compile
    compile --> jar["Mod JAR"]
    vanilla --> stage["元数据、资源、included 库与暂存"]
    jar --> stage
    stage --> zip["发行 ZIP / toGame"]
    stage --> run["隔离 runGame"]
    game --> run
```

游戏获取由 [StarsectorGamePlugin](../sdg-core/src/main/java/io/github/nanoforged/sdg/StarsectorGamePlugin.java) 独立注册。完整开发插件 [StarsectorPlugin](../sdg-core/src/main/java/io/github/nanoforged/sdg/StarsectorPlugin.java) 复用同一份配置和任务。映射维护者可以直接消费 `starsectorGame` 提供的惰性文件集合，自行决定编译、运行和打包的类路径。

## 默认依赖路径与档案获取

`FossicCatalog` 只接受 `thread_meta.uid == 3`、`language == en`、完整游戏、ZIP 和精确 `release_version`。平台优先精确匹配，再接受 universal；同一条件按附件 ID 选择。产品默认配置保持 en base。

普通代码 Mod 编译时执行 `acquireStarsectorApi` 和 `prepareStarsectorApi`，读取 `starfarer.api.jar` 及官方源码。`prepareStarsectorNamed` 和 `synthesizeStarsector` 依赖 `acquireStarsectorJars`，只读取游戏内容根目录下的二进制 JAR。`prepareRunGame` 才请求 `acquireStarsectorRuntime` 准备资源与平台原生库。

Apache Commons Compress 通过 `HttpRangeChannel` 读取 ZIP 目录和选中条目。API、JAR、完整运行包分别使用 256 KiB、1 MiB 和 4 MiB 的分块，每个通道保留最多 8 MiB 的分块数据。通道检查 HTTP 206、范围和归档标识，提取端校验路径、大小和 CRC。

缓存按来源和内容区分：

- Fossic 目录记录来源 URL、ETag 和 Last-Modified；在线任务支持条件请求，刷新依赖强制检查，离线只复用同来源数据。
- 新版本的文件先暂存并完成校验，再替换旧文件和目录索引。下载或 ZIP 校验失败时，原有离线内容仍可使用。发行包更新后只清理旧清单中已移除的文件。
- 同一次构建请求完整运行包及 JAR 或 API 时，Gradle 先准备运行包。SDG 核对目录来源、发行记录和所需文件的 CRC 后，直接从该缓存提取子集。已有运行包的工作区也可离线补齐 JAR 和 API。源码合成仅跟踪二进制 JAR 的变化。
- 本地安装覆盖使用实际内容文件作为 Gradle 输入，排除 Mod、存档、截图和日志。
- 映射、配方、工具及合成结果使用独立配置；普通 API 模式不解析这条依赖链。

游戏依赖通过内部配置和 Java SourceSet 的 compileOnly 接入。发布 Mod 时不把游戏工件写入 Maven 传递依赖，也不把游戏代码装进 Mod。

## 普通 Mod 的生产路径

`vanilla {}` 声明 ID、显示名称、作者、版本、依赖和 ModPlugin；额外字段通过 `extraMetadata` 扩展。默认资源根是 `assets/`，`data/`、`graphics/` 等目录保持游戏需要的路径。

`included` 使用标准 Gradle 依赖解析，复制传递库到 `libs/` 并生成一致的 `mod_info.json.jars`。声明其他 Mod 的元数据依赖不负责猜测其下载地址。

`stageMod` 汇总产物，`releaseZip` 制作发行 ZIP，`toGame` 部署到显式或推导的位置。Shadow JAR、自定义 JAR 和生成资源通过 Artifact Provider、任务依赖和 CopySpec 接入。编译器参数、toolchain、SourceSet、处理器与排除规则仍使用标准 Gradle API。BlackMagicLib 用于检查这些扩展点，没有项目名称或专用模式分支。

## 配方、统一引擎

NanoForm 目录结构为 `versions/<game>/<platform>/<language>-<variant>/`。每份配方包含 `recipe.properties`、`config.json`、映射及 provenance，以及声明的补丁或其他数据。

`verifyRecipe` 校验数据路径、命名空间、映射摘要、JVM main 入口、步骤类型和结果声明。`packageRecipe` 按 `config.data` 收集数据；`verifyPackagedRecipe` 再读取最终 ZIP，确认声明的数据全部存在。构建与发布都需要这些检查。

配方通过 Gradle module metadata 发布三类能力：配方数据、游戏额外库、工具 classpath。工具声明不自动拉取传递依赖；配方列出需要的完整工具集合。SDG 解析后生成坐标到本地文件的 artifact manifest，交给 Runtime 使用。

NanoFormRuntime 保留 NFRT 的图与缓存机制，Java 包名仍为 `net.neoforged.neoform.runtime`。Starsector CLI 接收调用方提供的 JAR、库、目录或 ZIP 配方，不要求 Minecraft manifest。通用步骤包括 mergeJars、strip、inject、patch、transformSources、recompile 和 mergeWithSources；其他步骤由配方的 Maven 工具定义。

当前 RC8 主链为：

```mermaid
flowchart LR
    input["三个游戏实现 JAR"] --> merged["合并"]
    merged --> named["TinyRemapper obf 到 named"]
    named --> normalized["规范化 namedJar"]
    normalized --> decompile["Vineflower 1.12.0 + sourcefix"]
    decompile --> patch["配方源码补丁"]
    patch --> compile["Java 17 重编译"]
    compile --> classes["gameJar"]
    compile --> combined["gameJarWithSources"]
    patch --> sources["sources"]
    sources --> combined
```

原版 API 作为外部库保留。调用方通过通用 workspace 配置在反编译前插入有序转换器、反编译后注入 Runtime 源码，并在重编译前应用 JST AT。图变换同时更新下游和结果引用，保证开发编译与开发运行消费相同的最终游戏工件。

## I18nHook 的安装归属

平台可以预设 Hook 安装，普通模组也可以独立声明转换器与源码注入。启用 Hook 的平台 userdev 包保存 tools GAV、runtime sources GAV、原始 MessagePack 库和与该 namedJar 对应的提取基线。它只携带 `project.json` 和 `sources/`，不携带译文或工作台状态。SDG 解包这份数据，解析发布的工具与源码，并通过统一引擎完成改写和注入。普通 Mod 不重复安装另一份 Runtime。

源码注入路径把原始 Runtime 编进合成游戏 JAR，编译和开发运行均使用 `org.msgpack:msgpack-core:0.9.12`。独立安装路径使用已重定位 MessagePack 的 shaded runtime JAR。两种方式各自可用，同一游戏工作区使用其中一种。

`starsector.runs.game.systemProperties` 可以显式配置 NanoForge bootstrap 的 `nanoforge.i18n.languagePack` 约定。NanoForge 在 Launch 配置完成、Mod 发现之前，通过游戏类加载器调用其可见 Runtime 的 `load(InputStream)`。未配置语言包时保留原文回退；已配置但文件缺失、Runtime 缺失或包无效时明确失败。加载方关闭输入流。

维护者使用 `prepareStarsectorNamed` 和 `extractStarsectorI18n` 为新游戏/映射基线准备提取工程；提取工具拒绝覆盖既有工程。更换输入基线后应创建新工程，并由译者工具迁移译文。提取工程、工具和注入源码参与相应缓存键；译文和语言包变化不要求重新编译游戏。

缓存键包含输入内容、配方数据、补丁、注入源码、动作和实际使用的工具文件。即使本地同一 SNAPSHOT 坐标重新构建，工具内容变化也会使相关节点失效。ZIP 数据摘要忽略条目顺序和时间戳，目录数据使用相对路径和内容。

## 映射与反编译修复的归属

Enigma 源命名和稳定 intermediary 由 Paragon 维护。枚举运行时名称、约定方法、桥接/覆盖关系和 JVM 入口在映射生产与导出层约束，NanoForm 按字节复制已校验导出。Enigma 枚举建议插件从原始字节码读取运行时名称，辅助人工命名。

RC8 配方的 `mappings-provenance.json` 记录最终导出、输入 JAR 和稳定表的摘要。更新配方时将 `mappings-named.tiny` 与该清单中的 `sha256`、`exportSha256` 和 Paragon 实际导出逐一比对。

sourcefix 负责可泛化的反编译缺陷，例如整数运算宽度、raw 集合和局部变量类型边界。它通过官方 Vineflower 插件机制加载，当前配方使用 1.12.0。版本相关源码修复留在 NanoForm 补丁中。发布时替换 sourcefix 的坐标只生成归档配置，不修改源映射或补丁。

## Userdev 和命名空间

开发命名空间默认随映射状态选择 named 或 obf，生产命名空间默认继承开发设置。NanoForge 的完整映射工作流默认 named。

每个 SourceSet 可独立配置 Mixin JSON、AP 和 refmap。AP 默认关闭；启用时，将 Tiny 映射转换为 SRG 输入，处理器生成 refmap 和补充映射。AP/refmap 路径与静态 Mixin 重映射互斥。

工作区 AT 要求映射和重编译配方。AT 同时打包到 `META-INF/starsector/access-transformers`，运行期由 NanoForge 在 LaunchWrapper 变换链中应用。`reobfJar` 是显式任务，默认 named 到 obf，输出独立 JAR，不自动替换发行产物。

## 开发运行与平台布局

`prepareRunGame` 准备 `run/game/`、Mod 和 CoreMod；`runGame` 使用配置的 Java launcher、JVM 参数、系统属性及平台 native。普通 Mod 通过暂存产物进入游戏加载器，项目 classes 和 included 库不加入系统 classpath。

| 本地输入 | 内容定位与默认部署 |
| --- | --- |
| Windows 安装根或 starsector-core | 按 API JAR 定位内容；Mod 部署到安装根 mods |
| Linux 平铺目录 | API、实现 JAR 和资源位于内容根；Mod 部署到根 mods |
| macOS app 外层、app 或 Java 目录 | 定位 Contents/Resources/Java；优先使用 app/mods，兼容已存在的旧 Java/mods |

隔离运行统一使用 `run/game/`，不把 Windows 的 starsector-core 名称套用到其他系统。旧运行目录保留，不参与新的 classpath。

受管 Mod 和 CoreMod 都记录身份与内容摘要。移除或改名后停用旧 ID，只删除仍与记录一致的受管文件。用户修改、其他 Mod、存档和截图保留。`generateStarsectorRuns` 生成 IntelliJ Gradle 配置及 VS Code workspace，调试入口等待 5005 端口。

## NanoForge 与 Flux 的运行期边界

Flux 默认执行 `prepare_runtime → discover_mods → assemble_mods → configure_mods → install_mod_hooks`。`IFluxLoaderExtension` 可以在冻结前调整顺序。`assemble_mods` 校验、排序并挂载容器，后续配置和变换器登记使用同一份快照。

`nanoForgeCompile` 使用平台的运行时变体。它与 `starsectorLaunch` 都能解析到同版本的公共接口、加载器核心和兼容层。兼容层在系统 classpath 注册发现 SPI，读取 `mods/coremods/` 下的 `IFluxCorePlugin`。`nanoForgeMixins` 单独解析 `-mixins.jar`，由 LaunchClassLoader 挂载。

在开发启动中，游戏已由 NFRT 合成为 named。`RunGame` 设置 `flux.remapping=false`，NanoForge 在 Mod 发现前加载可选语言包，在 `install_mod_hooks` 前登记 AT 和平台 Mixin。生产启动可由 NanoForge 在原版 obf 字节上使用 `patches`，再由 Flux 重映射。两种路径共用 RFB/LaunchWrapper 变换链。

## 发布边界与 MDK

跨仓库发布验证覆盖 SectorDevGradle、NanoFormRuntime、FluxModLoader、NanoForm、NanoForge、I18nHook 和 nanoforge-mdk 七个仓库。构建期使用 Java 21 的统一引擎，游戏与插件目标保持 Java 17。SDG 和 I18nHook 可使用 Java 17 构建。

五个插件标记指向四个实现模块，`sdg.game` 与 `sdg` 共用 `sdg-core`。两套模板由 `nanoforge-mdk` 以独立 Maven 坐标发布。MDK 版本与模板所选的 SDG 版本可分别升级。消费端通过自建 Maven 的插件标记加载实现模块。

默认发布不启用 NanoForge 的游戏工作区，也不自动 include 相邻 checkout。维护者可显式选择 composite、Maven local 或 `gameWorkspace`。具体坐标、发布顺序、所需版本锁定和验证命令见 [发布说明](publishing.md)。

## 验证范围

跨仓库脚本用本地夹具执行 vanilla 打包、CoreMod `runGame`、I18nHook 安装与加载，并核对发布版本及配置缓存。真实游戏的图形启动、原生库、存档和跨平台行为需要目标安装环境。具体命令见[本地发布验收](publishing.md#本地发布验收)。
