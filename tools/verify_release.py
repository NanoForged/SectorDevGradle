"""Build independent snapshots and consume Maven or JitPack coordinates in a file repository.

Published files are confined to a temporary file repository. This never pushes,
tags, calls the JitPack build service, downloads game archives, or starts a game.
Third-party artifacts may use the normal Gradle download cache; Maven local is empty.
"""

import argparse
from concurrent.futures import ThreadPoolExecutor
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import threading
import uuid
import xml.etree.ElementTree as ET
import zipfile


JITPACK_GROUP = "com.github.NanoForged"
MAVEN_GROUP = "io.github.nanoforged"
BOOTSTRAP = ("NanoFormRuntime", "FluxModLoader", "SectorDevGradle", "I18nHook")
IGNORED = shutil.ignore_patterns(
    ".git", ".gradle", ".idea", ".vscode", "build", "run", "runs",
    "__pycache__", "*.log", "*.iml", "out", ".gradle-user-home", "node_modules",
    "dist", ".npm-cache", ".tmp", "test-results", "playwright-report",
)


def read_suites(project):
    totals = dict(tests=0, failures=0, errors=0, skipped=0)
    for report in project.glob("**/build/test-results/test/TEST-*.xml"):
        suite = ET.parse(report).getroot()
        for key in totals:
            totals[key] += int(suite.get(key, 0))
    return totals


def maven_file(repository, coordinate, suffix):
    group, name, version = coordinate.split(":")
    directory = repository / group.replace(".", "/") / name / version
    file_version = version
    if version.endswith("-SNAPSHOT"):
        classifier, extension = suffix.rsplit(".", 1)
        metadata = ET.parse(directory / "maven-metadata.xml")
        entries = metadata.findall("versioning/snapshotVersions/snapshotVersion")
        matches = [entry.findtext("value") for entry in entries
                   if entry.findtext("extension") == extension
                   and entry.findtext("classifier", "") == classifier.removeprefix("-")]
        if len(matches) != 1:
            raise ValueError(f"Expected one snapshot file for {coordinate} {suffix}, found {matches}")
        file_version = matches[0]
    return directory / f"{name}-{file_version}{suffix}"


class Verification:
    def __init__(self, args):
        self.args = args
        self.work = Path(args.work_dir).resolve()
        self.workspace = Path(args.workspace).resolve()
        if self.work == self.workspace or self.work in self.workspace.parents:
            raise ValueError("The verification directory must not contain the workspace")
        self.work.mkdir(parents=True, exist_ok=True)
        self.maven = args.channel == "maven"
        self.version = args.version or ("0.1.0-SNAPSHOT" if self.maven else "local-validation")
        self.maven_path = "snapshots" if self.version.endswith("-SNAPSHOT") else "releases"
        self.repository = self.work / "repository"
        if self.maven:
            self.repository /= self.maven_path
        self.empty_local = self.work / "empty-maven-local"
        self.logs = self.work / "logs"
        self.logs.mkdir(exist_ok=True)
        self.state_file = self.work / "verification.json"
        self.state = json.loads(self.state_file.read_text("utf-8")) if self.state_file.exists() else {}
        if self.state and (self.state.get("channel", "jitpack") != args.channel
                           or self.state.get("version", "local-validation") != self.version):
            raise ValueError("Choose a separate verification directory for each publication channel and version")
        self.state["channel"] = args.channel
        self.state["version"] = self.version
        self.lock = threading.Lock()
        self.init_script = None
        if args.third_party_repository:
            self.prepare_third_party(Path(args.third_party_repository).resolve())

    def gav(self, repo, artifact):
        if not self.maven:
            group = JITPACK_GROUP if repo == "NanoForge" else f"{JITPACK_GROUP}.{repo}"
            return f"{group}:{artifact}:{self.version}"
        group = MAVEN_GROUP + {"NanoForge": ".nanoforge", "FluxModLoader": ".fml"}.get(repo, "")
        if repo == "I18nHook":
            artifact = "i18nhook-" + artifact
        if repo == "NanoForm":
            return f"{group}:starsector-nanoform:0.98a-RC8-windows-{self.version}"
        return f"{group}:{artifact}:{self.version}"

    def artifact_file(self, repo, artifact, suffix=".jar", repository=None):
        return maven_file(repository or self.repository, self.gav(repo, artifact), suffix)

    def prepare_third_party(self, source):
        verified = []
        target = self.work / "verified-third-party"
        for artifact in ("JarJarSelector", "JarJarMetadata"):
            relative = Path("net/neoforged") / artifact / "0.4.1"
            directory = source / relative
            metadata = json.loads((directory / f"{artifact}-0.4.1.module").read_text("utf-8"))
            for variant in metadata["variants"]:
                for item in variant.get("files", []):
                    if not item["name"].endswith("-sources.jar") and item["name"].endswith(".jar"):
                        binary = directory / item["name"]
                        digest = hashlib.sha256(binary.read_bytes()).hexdigest()
                        assert digest == item["sha256"], binary
                        if not any(entry["sha256"] == digest for entry in verified):
                            verified.append(dict(artifact=artifact, sha256=digest))
            shutil.copytree(directory, target / relative, dirs_exist_ok=True)
        self.init_script = self.work / "verified-third-party.init.gradle"
        self.init_script.write_text("""
allprojects {
    repositories {
        exclusiveContent {
            forRepository {
                maven { url = uri('%s') }
            }
            filter {
                includeModule('net.neoforged', 'JarJarSelector')
                includeModule('net.neoforged', 'JarJarMetadata')
            }
        }
    }
}
""" % target.as_uri().replace("'", "%27"), "utf-8")
        self.state["thirdPartyWorkaround"] = dict(
            reason="Selected local JarJar mirror for verification",
            binaries=verified, productionConfigurationChanged=False)
        self.save()

    def save(self):
        self.state_file.write_text(json.dumps(self.state, indent=2) + "\n", "utf-8")

    def snapshot(self, name):
        target = self.work / "snapshots" / name
        source = self.workspace / name

        def ignore(directory, names):
            ignored = IGNORED(directory, names)
            if name == "NanoForge" and Path(directory) == source:
                ignored.add("FluxModLoader")
            return ignored

        shutil.copytree(source, target, ignore=ignore, dirs_exist_ok=True)
        return target

    def run(self, name, project, tasks, properties=(), publish=False, repository_name=None, publish_to=None):
        env = os.environ.copy()
        env["JAVA_HOME"] = self.args.java_home
        for key in ("JITPACK", "GROUP", "ARTIFACT", "VERSION"):
            env.pop(key, None)
        destination = publish_to or self.repository
        publication = []
        if publish and self.maven:
            version = self.gav(repository_name or name, name).split(":")[-1]
            publication = [
                "--init-script", str(Path(__file__).with_name("nanoforged-maven.init.gradle").resolve()),
                f"-PnanoForgedStagingRoot={destination.parent}",
                f"-PpublicationVersion={version}",
            ]
            tasks = ["publishAllPublicationsToNanoForgedRepository" if task == "publish" else task
                     for task in tasks]
        elif publish:
            env.update(JITPACK="true", GROUP=JITPACK_GROUP, ARTIFACT=repository_name or name, VERSION=self.version)
            publication = [f"-PverificationRepository={destination.as_uri()}"]
        command = [
            self.args.gradle, "-p", str(project), *tasks,
            "--no-daemon", "--console=plain", "--stacktrace", "--max-workers=2",
            f"-Dmaven.repo.local={self.empty_local}",
            *publication,
            *properties,
        ]
        if self.args.offline:
            command.append("--offline")
        if self.init_script:
            command.extend(["--init-script", str(self.init_script)])
        log = self.logs / f"{name}.log"
        with log.open("w", encoding="utf-8") as output:
            result = subprocess.run(command, env=env, stdout=output, stderr=subprocess.STDOUT)
        entry = dict(exitCode=result.returncode, log=log.name, tests=read_suites(project))
        with self.lock:
            self.state[name] = entry
            self.save()
        print(f"{name}: exit={result.returncode}, tests={entry['tests']}, log={log}", flush=True)
        if result.returncode:
            lines = log.read_text("utf-8", errors="replace").splitlines()
            start = next((i for i, line in enumerate(lines) if line.startswith("FAILURE:")), max(0, len(lines) - 55))
            print("\n".join(lines[start:start + 55]), flush=True)
            raise RuntimeError(f"{name} failed; see {log}")

    def bootstrap(self):
        names = self.args.only or BOOTSTRAP
        snapshots = {name: self.snapshot(name) for name in names}
        # These builds have no dependency on another NanoForged repository.
        with ThreadPoolExecutor(max_workers=2) as pool:
            futures = [
                pool.submit(self.run, name, snapshots[name],
                            (["build"] if name != "I18nHook" else [":tools:build", ":runtime:build"])
                            + ["publish", "publishToMavenLocal"], publish=True)
                for name in names
            ]
            for future in futures:
                future.result()

    def downstream(self):
        sourcefix = self.gav("NanoFormRuntime", "vineflower-sourcefix")
        self.run("NanoForm", self.snapshot("NanoForm"), ["build", "publish", "publishToMavenLocal"],
                 [f"-PsourcefixArtifact={sourcefix}"], publish=True)
        self.run("NanoForge", self.snapshot("NanoForge"), ["build", "publish", "publishToMavenLocal"],
                 self.platform_dependencies(), publish=True)

    def platform_dependencies(self):
        return [
            f"-PnanoFormRuntimeArtifact={self.gav('NanoFormRuntime', 'nanoform-runtime')}",
            f"-PfluxModLoaderArtifact={self.gav('FluxModLoader', 'FluxModLoader')}",
            f"-PnanoFormRecipeArtifact={self.gav('NanoForm', '0.98a-RC8-windows-en-base')}@zip",
            f"-PdependencyRepository={self.repository.as_uri()}",
        ]

    def consumer(self):
        consumers = self.work / "consumers"
        for kind in self.args.consumer_kind:
            target = consumers / kind
            target.mkdir(parents=True, exist_ok=True)
            archive = self.artifact_file("SectorDevGradle", "sdg-core", f"-{kind}-mdk.zip")
            with zipfile.ZipFile(archive) as z:
                assert "gradlew" in z.namelist() and "gradle/wrapper/gradle-wrapper.jar" in z.namelist()
                properties = z.read("gradle.properties").decode().splitlines()
                assert f"sdgVersion={self.version}" in properties
                assert f"sdgUseJitPack={str(not self.maven).lower()}" in properties
                z.extractall(target)
            with (target / "gradle.properties").open("a", encoding="utf-8") as props:
                props.write(f"\nsdgPluginRepository={self.repository.as_uri()}\n")
                props.write(f"sdgDependencyRepository={self.repository.as_uri()}\n")
                if kind == "coremod":
                    props.write(f"sdgNanoForgeArtifact={self.gav('NanoForge', 'NanoForge')}\n")
            if kind == "vanilla":
                # A real compile/packaging check with a tiny original-API fixture.
                game = target / "fixture-game"
                source = game / "source/com/fs/starfarer/api/BaseModPlugin.java"
                source.parent.mkdir(parents=True, exist_ok=True)
                source.write_text(
                    "package com.fs.starfarer.api; public class BaseModPlugin { "
                    "public void onApplicationLoad() throws Exception {} }", "utf-8")
                classes = game / "classes"
                classes.mkdir(exist_ok=True)
                javac = Path(self.args.java_home) / "bin" / ("javac.exe" if os.name == "nt" else "javac")
                subprocess.run([str(javac), "--release", "17", "-d", str(classes), str(source)], check=True)
                with zipfile.ZipFile(game / "starfarer.api.jar", "w") as z:
                    for item in classes.rglob("*.class"):
                        z.write(item, item.relative_to(classes).as_posix())
                with zipfile.ZipFile(game / "starfarer.api.zip", "w") as z:
                    z.write(source, "com/fs/starfarer/api/BaseModPlugin.java")
                self.run("consumer-vanilla", target, ["build", "generateStarsectorRuns", "--configuration-cache"],
                         [f"-PstarsectorLocalGame={game}"])
                self.run("consumer-vanilla-cache", target, ["build", "generateStarsectorRuns", "--configuration-cache"],
                         [f"-PstarsectorLocalGame={game}"])
                assert "Reusing configuration cache." in (self.logs / "consumer-vanilla-cache.log").read_text("utf-8")
            else:
                with (target / "build.gradle").open("a", encoding="utf-8") as build:
                    build.write("""
tasks.register('verifyPublishedDependencies') {
    doLast {
        ['starsectorRuntime', 'starsectorRecipe', 'starsectorRuntimeTools',
         'starsectorGameLibraries', 'nanoForgeCompile', 'nanoForgeMixins', 'starsectorLaunch'].each {
            def resolved = configurations.getByName(it).files
            assert !resolved.empty : "No files from ${it}"
            println("${it}: ${resolved.collect { it.name }.sort()}")
        }
    }
}
""")
                self.run("consumer-coremod", target, [
                    "verifyPublishedDependencies", "generateStarsectorRuns", "--no-configuration-cache"])
                self.run("consumer-coremod-ide", target, ["generateStarsectorRuns", "--configuration-cache"])
                self.run("consumer-coremod-ide-cache", target, ["generateStarsectorRuns", "--configuration-cache"])
                assert "Reusing configuration cache." in (self.logs / "consumer-coremod-ide-cache.log").read_text("utf-8")
                self.launch_coremod_fixture(target)
        self.verify_metadata()

    def launch_coremod_fixture(self, target):
        """Exercise the packaged MDK's SPI, AT, both Mixin configurations and the real loader."""
        self.game_fixture(target, "0.98a-RC8", {
            "com/fs/starfarer/StarfarerLauncher": """package com.fs.starfarer;
public class StarfarerLauncher {
    private static String logger = "fixture-logger";
    public static void main(String[] args) throws Exception {
        Class.forName("io.github.nanoforged.nanoforge.NanoForge").getMethod("getInstance").invoke(null);
        com.fs.starfarer.loading.scripts.ScriptStore.createSourceClassLoader(StarfarerLauncher.class.getClassLoader());
        System.out.println("Platform fixture completed");
    }
}
""",
            "com/fs/starfarer/loading/scripts/ScriptStore": """package com.fs.starfarer.loading.scripts;
public class ScriptStore {
    private static java.util.List<String> jarFiles = java.util.List.of();
    public static void createSourceClassLoader(ClassLoader parent) {}
}
""",
        })
        with (target / "build.gradle").open("a", encoding="utf-8") as build:
            build.write("""
starsector {
    platform = 'windows'
    runs.game.systemProperties.put('java.awt.headless', 'true')
}
""")
        self.run("consumer-coremod-launch", target, ["runGame", "--configuration-cache"],
                 [f"-PstarsectorLocalGame={target / 'game'}", f"-PstarsectorRecipe={target / 'recipe'}"])
        output = (self.logs / "consumer-coremod-launch.log").read_text("utf-8", errors="replace")
        assert "COREMOD io.github.nanoforged.nanoforge.core.access.ModAccessTransformer" in output, output
        assert output.count("Example CoreMod loaded; launcher logger = fixture-logger") == 1, output
        assert output.count("Platform fixture completed") == 1, output

    def game_fixture(self, target, version, sources):
        """Compile a tiny local game and a matching recipe without using any installed game files."""
        game = target / "game"
        game.mkdir(exist_ok=True)
        classes = target / "fixture-classes"
        api = "package fixture; public interface Api {}"
        files = []
        for name, code in {**sources, "fixture/Api": api}.items():
            file = target / "fixture-sources" / (name + ".java")
            file.parent.mkdir(parents=True, exist_ok=True)
            file.write_text(code, "utf-8")
            files.append(str(file))
        javac = Path(self.args.java_home) / "bin" / ("javac.exe" if os.name == "nt" else "javac")
        subprocess.run([str(javac), "--release", "17", "-d", str(classes), *files], check=True)
        for filename in ("starfarer_obf.jar", "starfarer.api.jar", "fs.common_obf.jar", "fs.sound_obf.jar"):
            with zipfile.ZipFile(game / filename, "w") as package:
                if filename == "starfarer_obf.jar":
                    for name in sources:
                        package.write(classes / (name + ".class"), name + ".class")
                elif filename == "starfarer.api.jar":
                    package.write(classes / "fixture/Api.class", "fixture/Api.class")
        with zipfile.ZipFile(game / "starfarer.api.zip", "w") as package:
            package.writestr("fixture/Api.java", api)
        recipe = target / "recipe"
        recipe.mkdir(exist_ok=True)
        mappings = "".join(f"c\t{name}\t{name}\n" for name in sources)
        (recipe / "mappings.tiny").write_text("tiny\t2\t0\tobf\tnamed\n" + mappings, "utf-8")
        (recipe / "config.json").write_text(json.dumps(dict(
            spec=1, version=version, java_target=17, encoding="UTF-8",
            data={"mappings": "mappings.tiny"},
            steps={"main": [
                {"type": "mergeJars", "name": "normalize", "input": "{starfarer_obf}"},
                {"type": "decompile", "input": "{normalizeOutput}"},
                {"type": "recompile", "sources": "{decompileOutput}"},
                {"type": "mergeWithSources", "classes": "{recompileOutput}", "sources": "{decompileOutput}"},
            ]},
            functions={"decompile": {
                "classpath": ["org.vineflower:vineflower:1.12.0", self.gav("NanoFormRuntime", "vineflower-sourcefix")],
                "main_class": "org.jetbrains.java.decompiler.main.decompiler.ConsoleDecompiler",
                "args": ["--log-level=WARN", "--include-runtime=current", "--override-annotation=false",
                         "--remove-synthetic=false", "--pattern-matching=false", "--decompile-switch-expressions=false",
                         "-cfg", "{listLibrariesOutput}", "{input}", "{output}"],
            }},
            libraries={"main": []},
            results={"main": {"namedJar": "normalize.output", "sources": "decompile.output",
                              "gameJar": "recompile.output", "gameJarWithSources": "mergeWithSources.output"}},
        ), indent=2) + "\n", "utf-8")

    def i18n(self):
        """Install a platform-owned Hook baseline through the published SDG plugin."""
        target = self.work / "consumers" / ("i18n-" + uuid.uuid4().hex[:10])
        target.mkdir(parents=True)
        archive = self.artifact_file("SectorDevGradle", "sdg-core", "-coremod-mdk.zip")
        with zipfile.ZipFile(archive) as package:
            package.extractall(target)
        self.game_fixture(target, "fixture", {"fixture/Game": """package fixture;
public class Game {
    public static String first() { return "Hello"; }
    private static String second() { return "Hello"; }
}
"""})
        java = Path(self.args.java_home) / "bin" / ("java.exe" if os.name == "nt" else "java")
        javac = java.with_name("javac.exe" if os.name == "nt" else "javac")
        (target / "access.cfg").write_text("public fixture.Game second()Ljava/lang/String;\n", "utf-8")
        hook_repository = target / "platform-repository"
        if self.maven:
            hook_repository /= self.maven_path
        build_prefix = f"""
plugins {{ id 'io.github.nanoforged.sdg.nanoforge' version '{self.version}' }}
repositories {{
    maven {{ url = uri('{hook_repository.as_uri()}'); metadataSources {{ gradleMetadata(); mavenPom() }} }}
    maven {{ url = uri('{self.repository.as_uri()}'); metadataSources {{ gradleMetadata(); mavenPom() }} }}
    mavenCentral()
    maven {{ url = 'https://maven.fabricmc.net/'; content {{ includeGroup 'net.fabricmc' }} }}
    maven {{ url = 'https://maven.neoforged.net/releases/'; content {{ includeGroupByRegex 'net\\\\.neoforged(\\\\..*)?' }} }}
    maven {{ url = 'https://nexus.gtnewhorizons.com/repository/releases/'; content {{ includeGroupByRegex 'com\\\\.gtnewhorizons(\\\\..*)?' }} }}
}}
starsector {{
    platform = 'windows'
    localGameDirectory = layout.projectDirectory.dir('game')
    mappings.recipeDirectory = layout.projectDirectory.dir('recipe')
}}
userdev {{ accessTransformers.from('access.cfg') }}
"""
        (target / "build.gradle").write_text(build_prefix.replace("sdg.nanoforge'", "sdg.userdev'") + """
starsector {
    version = 'fixture'
    mappings.enabled = true
    i18n.projectDirectory = layout.projectDirectory.dir('extracted')
}
""", "utf-8")
        with (target / "gradle.properties").open("a", encoding="utf-8") as props:
            props.write(f"\nsdgPluginRepository={self.repository.as_uri()}\n")
            props.write(f"sdgNanoForgeArtifact={self.gav('NanoForge', 'NanoForge')}\n")
            props.write(f"sdgI18nToolArtifact={self.gav('I18nHook', 'tools')}\n")
            props.write(f"sdgRuntimeArtifact={self.gav('NanoFormRuntime', 'nanoform-runtime')}\n")
            props.write(f"sdgRecipeArtifact={self.gav('NanoForm', '0.98a-RC8-windows-en-base')}@zip\n")
        self.run("i18n-extract", target, ["extractStarsectorI18n", "--configuration-cache"])
        extracted = target / "extracted"
        project = json.loads((extracted / "project.json").read_text("utf-8"))
        game_entry = next(item for item in project["classes"] if item["className"] == "fixture/Game")
        pack = target / "zh-CN.msgpack"
        pack.write_bytes(messagepack(["I18nHook", 1, "zh-CN",
                                    [[game_entry["id"], [["Hello", "你好", [[1, ""]]]]]]]))
        self.run("NanoForge-i18n-publication", self.snapshot("NanoForge"), ["publish"], self.platform_dependencies() + [
            "-PnanoForgeGameVersion=fixture", "-PnanoForgeGamePlatform=windows",
            "-PnanoForgeI18nEnabled=true",
            f"-Pi18nHookToolArtifact={self.gav('I18nHook', 'tools')}",
            f"-Pi18nHookRuntimeSourcesArtifact={self.gav('I18nHook', 'runtime')}:sources",
            f"-PnanoForgeI18nProject={extracted}",
        ], publish=True, repository_name="NanoForge", publish_to=hook_repository)
        # The mod selects the platform, not the Hook implementation or its sources.
        properties = (target / "gradle.properties").read_text("utf-8")
        (target / "gradle.properties").write_text("\n".join(
            line for line in properties.splitlines() if not line.startswith(
                ("sdgI18nToolArtifact=", "sdgRuntimeArtifact=", "sdgRecipeArtifact="))) + "\n", "utf-8")
        (target / "build.gradle").write_text(build_prefix + """
tasks.register('verifyHookWiring') {
    doLast {
        assert starsector.i18n.enabled.get()
        assert !tasks.named('runGame').get().gameProperties.get().containsKey('nanoforge.i18n.languagePack')
        file('hook-libraries.txt').text = configurations.starsectorI18nLibraries.asPath
    }
}
""", "utf-8")
        self.run("i18n-install", target, ["synthesizeStarsector", "--configuration-cache"])
        # Translations and language packs are not preprocessing inputs.
        translations = target / "build/starsector/nanoforge-userdev/i18n/translations"
        translations.mkdir()
        (translations / "unrelated.json").write_text('{"edited":true}\n', "utf-8")
        self.run("i18n-install-cache", target, ["synthesizeStarsector", "--configuration-cache"])
        cached = (self.logs / "i18n-install-cache.log").read_text("utf-8")
        assert "Reusing configuration cache." in cached
        assert ":synthesizeStarsector UP-TO-DATE" in cached
        self.run("i18n-wiring", target, ["verifyHookWiring", "--no-configuration-cache"])
        output = target / "build/starsector/synthesized/starsector-game.jar"
        with zipfile.ZipFile(output) as package:
            assert package.namelist().count("io/github/nanoforged/i18nhook/I18nHook.class") == 1
            assert not any(name.startswith("io/github/nanoforged/i18nhook/internal/msgpack/") for name in package.namelist())
        probe = target / "InstallationProbe.java"
        probe.write_text("""
import java.net.URLClassLoader;
import java.nio.file.Path;
public class InstallationProbe {
    public static void main(String[] args) throws Exception {
        var paths = new java.util.ArrayList<java.net.URL>();
        paths.add(Path.of(args[0]).toUri().toURL());
        for (var file : args[1].split(java.util.regex.Pattern.quote(java.io.File.pathSeparator)))
            paths.add(Path.of(file).toUri().toURL());
        try (var loader = new URLClassLoader(paths.toArray(java.net.URL[]::new), ClassLoader.getPlatformClassLoader())) {
            var game = loader.loadClass("fixture.Game");
            var first = game.getMethod("first");
            var second = game.getDeclaredMethod("second");
            second.setAccessible(true);
            if (!"Hello".equals(first.invoke(null))) throw new AssertionError("Original fallback");
            System.setProperty("nanoforge.i18n.languagePack", args[2]);
            Class.forName("io.github.nanoforged.nanoforge.core.i18n.I18nHookBootstrap")
                .getMethod("loadConfigured", ClassLoader.class).invoke(null, loader);
            if (!"你好".equals(first.invoke(null)) || !"".equals(second.invoke(null)))
                throw new AssertionError("Default translation / empty ordinal override");
            var runtime = loader.loadClass("io.github.nanoforged.i18nhook.I18nHook");
            if (runtime.getClassLoader() != loader) throw new AssertionError("Wrong runtime loader");
            runtime.getMethod("reset").invoke(null);
            if (!"Hello".equals(first.invoke(null))) throw new AssertionError("Reset");
            if (args[3].equals("injected") && !java.lang.reflect.Modifier.isPublic(second.getModifiers()))
                throw new AssertionError("Workspace AT missing");
        }
        System.out.println("Installed " + args[3] + " runtime; default, ordinal, reset and loader identity passed");
    }
}
""", "utf-8")
        probe_classes = target / "probe-classes"
        subprocess.run([str(javac), "--release", "17", "-encoding", "UTF-8", "-d", str(probe_classes), str(probe)], check=True)
        nano_forge = self.artifact_file("NanoForge", "NanoForge", repository=hook_repository)
        libraries = (target / "hook-libraries.txt").read_text("utf-8")
        probe_command = [str(java), "-Xverify:all", "-cp", os.pathsep.join((str(probe_classes), str(nano_forge))), "InstallationProbe"]
        probe_log = self.logs / "i18n-runtime-probe.log"
        with probe_log.open("w", encoding="utf-8") as log:
            subprocess.run([*probe_command, str(output), libraries, str(pack), "injected"], stdout=log, stderr=subprocess.STDOUT, check=True)
            tools = self.artifact_file("I18nHook", "tools")
            instrumented = target / "standalone-hooked.jar"
            subprocess.run([str(java), "-jar", str(tools), "instrument",
                            "--input", str(target / "build/starsector/named/starsector-named.jar"),
                            "--project", str(extracted), "--output", str(instrumented)],
                           stdout=log, stderr=subprocess.STDOUT, check=True)
            runtime = self.artifact_file("I18nHook", "runtime")
            subprocess.run([*probe_command, str(instrumented), str(runtime), str(pack), "shaded"],
                           stdout=log, stderr=subprocess.STDOUT, check=True)
        self.state["i18n"] = dict(
            platformOwnsInstallation=True, modSelectsPlatformOnly=True, injectedRuntimeCopies=1,
            publishedSourcesUsed=True, originalMessagePackResolved=True, shadedRuntimeSeparatelyVerified=True,
            gameLoaderIdentity=True, defaultTranslation=True, emptyOrdinalOverride=True, reset=True,
            workspaceAt=True, uninitializedHookPreservesOriginal=True, configurationCacheReused=True, translationsDoNotRecompile=True,
            gameArchiveDownloaded=False, realGameStarted=False, log=probe_log.name)
        self.save()
        print(f"I18nHook platform installation and both runtime modes passed; {probe_log}", flush=True)

    def verify_metadata(self):
        expected = {
            "SectorDevGradle": ("sdg-core", "sdg-vanilla", "sdg-userdev", "sdg-nanoforge"),
            "NanoFormRuntime": ("nanoform-runtime", "vineflower-sourcefix"),
            "FluxModLoader": ("FluxModLoader", "flux-api", "flux-coremod-compat"),
            "NanoForm": ("0.98a-RC8-windows-en-base",),
            "NanoForge": ("NanoForge",),
        }
        required = {self.gav(repo, module) for repo, modules in expected.items() for module in modules}
        for coordinate in sorted(required):
            module = maven_file(self.repository, coordinate, ".module")
            data = json.loads(module.read_text("utf-8"))
            component = data["component"]
            assert ":".join(component[key] for key in ("group", "module", "version")) == coordinate, component
            for variant in data["variants"]:
                for dependency in variant.get("dependencies", []):
                    if dependency["group"].startswith((MAVEN_GROUP, JITPACK_GROUP)):
                        resolved = f"{dependency['group']}:{dependency['module']}:{dependency['version']['requires']}"
                        assert resolved in required, (coordinate, resolved)
        for artifact in ("tools", "runtime"):
            pom = ET.parse(self.artifact_file("I18nHook", artifact, ".pom")).getroot()
            ns = {"m": "http://maven.apache.org/POM/4.0.0"}
            assert pom.find("m:dependencies", ns) is None, "Shaded publications must be self-contained"
            with zipfile.ZipFile(self.artifact_file("I18nHook", artifact, "-sources.jar")) as archive:
                assert any(name.endswith(".java") for name in archive.namelist())
            with zipfile.ZipFile(self.artifact_file("I18nHook", artifact)) as archive:
                if artifact == "runtime":
                    assert "io/github/nanoforged/i18nhook/I18nHook.class" in archive.namelist()
                    assert any(name.startswith("io/github/nanoforged/i18nhook/internal/msgpack/") for name in archive.namelist())
                    assert not any(name.startswith("org/msgpack/") for name in archive.namelist())
        for suffix, module in (("", "sdg-core"), (".game", "sdg-core"), (".vanilla", "sdg-vanilla"),
                               (".userdev", "sdg-userdev"), (".nanoforge", "sdg-nanoforge")):
            plugin = "io.github.nanoforged.sdg" + suffix
            marker = maven_file(self.repository, f"{plugin}:{plugin}.gradle.plugin:{self.version}", ".pom")
            pom = ET.parse(marker).getroot()
            ns = {"m": "http://maven.apache.org/POM/4.0.0"}
            dependency = pom.find("m:dependencies/m:dependency", ns)
            coordinate = ":".join(dependency.findtext("m:" + field, namespaces=ns)
                                  for field in ("groupId", "artifactId", "version"))
            assert coordinate == self.gav("SectorDevGradle", module), coordinate
        for kind in ("vanilla", "coremod"):
            assert self.artifact_file("SectorDevGradle", "sdg-core", f"-{kind}-mdk.zip").is_file()
        with zipfile.ZipFile(self.artifact_file("NanoForm", "0.98a-RC8-windows-en-base", ".zip")) as z:
            config = json.loads(z.read("config.json"))
            assert self.gav("NanoFormRuntime", "vineflower-sourcefix") in config["functions"]["decompile"]["classpath"]
            original = self.workspace / "NanoForm/versions/0.98a-RC8/windows/en-base/mappings-named.tiny"
            assert hashlib.sha256(z.read(config["data"]["mappings"])).digest() == hashlib.sha256(original.read_bytes()).digest()
        with zipfile.ZipFile(self.artifact_file("NanoForge", "NanoForge", "-userdev.zip")) as z:
            profile = json.loads(z.read("config.json"))
            assert profile["recipeArtifact"] == self.gav("NanoForm", "0.98a-RC8-windows-en-base") + "@zip"
            assert profile["runtimeArtifact"] == self.gav("NanoFormRuntime", "nanoform-runtime")
            assert profile["spec"] == 2
            assert "hostArtifact" not in profile
        self.state["metadata"] = dict(moduleCount=len(required), dependencyCoordinatesVerified=True, mappingsUnchanged=True)
        if not self.maven:
            self.state["metadata"]["noLocalSnapshotDependencies"] = True
        self.save()


def messagepack(value):
    """Encode the small fixed test vector without an extra Python dependency."""
    if isinstance(value, list):
        assert len(value) < 16
        return bytes([0x90 + len(value)]) + b"".join(messagepack(item) for item in value)
    if isinstance(value, int):
        assert 0 <= value < 128
        return bytes([value])
    encoded = value.encode("utf-8")
    if len(encoded) < 32:
        return bytes([0xA0 + len(encoded)]) + encoded
    assert len(encoded) < 256
    return bytes([0xD9, len(encoded)]) + encoded


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--workspace", required=True)
    parser.add_argument("--work-dir", required=True)
    parser.add_argument("--gradle", required=True)
    parser.add_argument("--java-home", required=True)
    parser.add_argument("--channel", choices=("maven", "jitpack"), default="maven")
    parser.add_argument("--version", help="Version for the isolated repository, including a possible -SNAPSHOT suffix")
    parser.add_argument("--phase", choices=("bootstrap", "downstream", "i18n", "consumer", "all"), default="all")
    parser.add_argument("--only", nargs="+", choices=BOOTSTRAP)
    parser.add_argument("--offline", action="store_true")
    parser.add_argument("--consumer-kind", nargs="+", choices=("vanilla", "coremod"), default=("vanilla", "coremod"))
    parser.add_argument("--third-party-repository", help="Optional audited JarJar 0.4.1 file mirror, for local network failures only")
    args = parser.parse_args()
    check = Verification(args)
    for phase in ("bootstrap", "downstream", "i18n", "consumer"):
        if args.phase in ("all", phase):
            getattr(check, phase)()


if __name__ == "__main__":
    main()
