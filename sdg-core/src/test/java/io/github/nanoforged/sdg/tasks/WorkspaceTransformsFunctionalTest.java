package io.github.nanoforged.sdg.tasks;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.gradle.testkit.runner.GradleRunner;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class WorkspaceTransformsFunctionalTest {
    @TempDir Path root;

    private String inspect() {
        return GradleRunner.create().withPluginClasspath().withProjectDir(root.toFile())
                .withArguments(List.of("inspectWorkspace", "--offline", "--configuration-cache", "--max-workers=1", "--stacktrace"))
                .build().getOutput();
    }

    @Test void preservesDeclarationOrderAndDoesNotResolveDisabledToolsOrNamedWorkspaceInputs() throws Exception {
        Files.writeString(root.resolve("settings.gradle"), "rootProject.name = 'workspace'");
        Files.writeString(root.resolve("tool.jar"), "local executable tool");
        Files.writeString(root.resolve("build.gradle"), """
                plugins { id 'io.github.nanoforged.sdg' }
                starsector {
                    version = 'fixture'
                    transforms {
                        zFirst { tool = layout.projectDirectory.file('tool.jar'); arguments = ['{input}', '{output}'] }
                        aSecond { tool = layout.projectDirectory.file('tool.jar'); arguments = ['{input}', '{output}'] }
                        disabled { enabled = false; toolArtifact = 'unavailable:tool:never-published' }
                    }
                }
                tasks.register('inspectWorkspace') {
                    inputs.property('transforms', providers.provider { tasks.named('synthesizeStarsector').get().transforms.get() })
                    inputs.property('namedTransforms', providers.provider { tasks.named('prepareStarsectorNamed').get().transforms.get() })
                    inputs.property('namedTools', providers.provider { tasks.named('prepareStarsectorNamed').get().transformTools.files.size() })
                    doLast {
                        def configs = inputs.properties.transforms.collect { new groovy.json.JsonSlurper().parseText(it) }
                        assert configs*.id == ['zFirst', 'aSecond']
                        assert inputs.properties.namedTransforms.empty
                        assert inputs.properties.namedTools == 0
                        println('ORDERED_WORKSPACE_OK')
                    }
                }
                """);
        assertTrue(inspect().contains("ORDERED_WORKSPACE_OK"));
        assertTrue(inspect().contains("Reusing configuration cache."));
    }

    @Test void hookInstallationNeedsNoBootstrapOrLanguagePackAndHashesOnlyExtractionInputs() throws Exception {
        Files.writeString(root.resolve("settings.gradle"), "rootProject.name = 'hook-install'");
        Files.writeString(root.resolve("tool.jar"), "local executable tool");
        Files.createDirectories(root.resolve("catalog/sources"));
        Files.writeString(root.resolve("catalog/project.json"), "{}");
        Files.createDirectories(root.resolve("catalog/translations"));
        Files.writeString(root.resolve("catalog/translations/zh.json"), "{}");
        Files.writeString(root.resolve("build.gradle"), """
                plugins { id 'io.github.nanoforged.sdg' }
                abstract class PrepareCatalog extends DefaultTask {
                    @OutputDirectory abstract org.gradle.api.file.DirectoryProperty getOutputDirectory()
                    @TaskAction void generate() {
                        def dir = outputDirectory.get().asFile
                        new File(dir, 'sources').mkdirs()
                        new File(dir, 'project.json').text = '{}'
                        new File(dir, 'translations').mkdirs()
                        new File(dir, 'translations/zh.json').text = '{}'
                    }
                }
                def catalog = tasks.register('prepareCatalog', PrepareCatalog) {
                    outputDirectory = layout.buildDirectory.dir('generated-catalog')
                }
                starsector {
                    version = 'fixture'
                    mappings.enabled = true
                    i18n { enabled = true; projectDirectory = catalog.flatMap { it.outputDirectory } }
                    transforms.named('i18nHook') { tool = layout.projectDirectory.file('tool.jar') }
                }
                tasks.register('inspectWorkspace') {
                    inputs.property('transforms', providers.provider { tasks.named('synthesizeStarsector').get().transforms.get() })
                    inputs.files(tasks.named('synthesizeStarsector').get().transformData)
                    doLast {
                        def config = new groovy.json.JsonSlurper().parseText(inputs.properties.transforms[0])
                        assert config.id == 'i18nHook'
                        assert config.args[0] == 'instrument'
                        assert config.inputs.collect { new File(it).name }.sort() == ['project.json', 'sources']
                        println('INSTALL_ONLY_OK')
                    }
                }
                """);
        assertTrue(inspect().contains("INSTALL_ONLY_OK"));
    }

    @Test void recipeToolsSelectExternalClasspathArtifactsWhenShadowVariantsAlsoExist() throws Exception {
        Files.writeString(root.resolve("settings.gradle"), "rootProject.name = 'tool-variants'");
        var recipe = Files.createDirectories(root.resolve("repo/fixture/recipe/1"));
        Files.writeString(recipe.resolve("recipe-1.module"), """
                {"formatVersion":"1.1","component":{"group":"fixture","module":"recipe","version":"1"},
                 "variants":[{"name":"tools","attributes":{"org.gradle.usage":"java-runtime"},
                   "capabilities":[{"group":"fixture","name":"recipe-tools","version":"1"}],
                   "dependencies":[{"group":"fixture","module":"tool","version":{"requires":"1"}},
                                   {"group":"fixture","module":"bundle","version":{"requires":"1"}}]}]}
                """);
        var tool = Files.createDirectories(root.resolve("repo/fixture/tool/1"));
        Files.writeString(tool.resolve("tool-1.jar"), "external classpath artifact");
        Files.writeString(tool.resolve("tool-1-all.jar"), "shadowed standalone artifact");
        Files.writeString(tool.resolve("tool-1.module"), """
                {"formatVersion":"1.1","component":{"group":"fixture","module":"tool","version":"1"},
                 "variants":[
                   {"name":"runtimeElements","attributes":{"org.gradle.usage":"java-runtime","org.gradle.dependency.bundling":"external"},
                    "files":[{"name":"tool-1.jar","url":"tool-1.jar"}]},
                   {"name":"shadowRuntimeElements","attributes":{"org.gradle.usage":"java-runtime","org.gradle.dependency.bundling":"shadowed"},
                    "files":[{"name":"tool-1-all.jar","url":"tool-1-all.jar"}]}]}
                """);
        var bundle = Files.createDirectories(root.resolve("repo/fixture/bundle/1"));
        Files.writeString(bundle.resolve("bundle-1.jar"), "standalone bundle");
        Files.writeString(bundle.resolve("bundle-1.module"), """
                {"formatVersion":"1.1","component":{"group":"fixture","module":"bundle","version":"1"},
                 "variants":[
                   {"name":"shadowRuntimeElements","attributes":{"org.gradle.usage":"java-runtime","org.gradle.dependency.bundling":"shadowed"},
                    "files":[{"name":"bundle-1.jar","url":"bundle-1.jar"}]}]}
                """);
        Files.writeString(root.resolve("build.gradle"), """
                plugins { id 'io.github.nanoforged.sdg' }
                repositories { maven { url = uri('repo'); metadataSources { gradleMetadata() } } }
                starsector { version = 'fixture'; mappings.recipeArtifact = 'fixture:recipe:1@zip' }
                starsector.transforms {
                    published { toolArtifact = 'fixture:tool:1'; arguments = ['{input}', '{output}'] }
                }
                tasks.register('inspectWorkspace') {
                    inputs.files(configurations.starsectorRuntimeTools)
                    inputs.files(tasks.named('synthesizeStarsector').get().transformTools)
                    inputs.property('transforms', providers.provider { tasks.named('synthesizeStarsector').get().transforms.get() })
                    doLast {
                        assert inputs.files.files.collect { it.name }.sort() == ['bundle-1.jar', 'tool-1.jar']
                        assert new groovy.json.JsonSlurper().parseText(inputs.properties.transforms[0]).id == 'published'
                        println('EXTERNAL_TOOL_VARIANT_OK')
                    }
                }
                """);
        assertTrue(inspect().contains("EXTERNAL_TOOL_VARIANT_OK"));
        assertTrue(inspect().contains("Reusing configuration cache."));
    }
}
