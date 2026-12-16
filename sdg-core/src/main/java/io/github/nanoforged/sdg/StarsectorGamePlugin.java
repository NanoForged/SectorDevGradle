package io.github.nanoforged.sdg;

import io.github.nanoforged.sdg.archive.FossicCatalog;
import io.github.nanoforged.sdg.archive.GameArchive.Scope;
import io.github.nanoforged.sdg.tasks.AcquireGame;
import io.github.nanoforged.sdg.tasks.CombineApiSources;
import java.util.Locale;
import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.tasks.TaskProvider;

/** Standalone game acquisition for mappings, platform maintenance and custom build scripts. */
public final class StarsectorGamePlugin implements Plugin<Project> {
    @Override
    public void apply(Project project) {
        var tasks = project.getTasks();
        var api = tasks.register("acquireStarsectorApi", AcquireGame.class);
        var jars = tasks.register("acquireStarsectorJars", AcquireGame.class);
        var runtime = tasks.register("acquireStarsectorRuntime", AcquireGame.class);
        var game = project.getExtensions().create("starsectorGame", StarsectorGameExtension.class, jars, runtime);
        var providers = project.getProviders();
        var root = project.getLayout().getProjectDirectory();
        String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        game.getPlatform().convention(os.contains("win") ? "windows" : os.contains("mac") ? "macos" : "linux");
        game.getCatalogUrl().convention(providers.gradleProperty("starsectorCatalogUrl").orElse(FossicCatalog.DEFAULT_URL));
        game.getLocalGameDirectory().convention(root.dir(providers.gradleProperty("starsectorLocalGame")));
        game.getCacheDirectory().convention(root.dir(".gradle/starsector"));
        configure(api, game, Scope.API, "Fetch the official API and its sources.");
        configure(jars, game, Scope.JARS, "Fetch only the original top-level game JARs and libraries.");
        configure(runtime, game, Scope.RUNTIME, "Fetch the complete game runtime including assets and natives.");
        // An actual launch needs all three views. Standalone compilation must still skip the runtime.
        api.configure(task -> task.mustRunAfter(runtime));
        jars.configure(task -> task.mustRunAfter(runtime));
        tasks.register("prepareStarsectorApi", CombineApiSources.class, task -> {
            task.setGroup(StarsectorPlugin.GROUP);
            task.getClasses().set(api.flatMap(t -> t.getOutputDirectory().file("starfarer.api.jar")));
            task.getSources().set(api.flatMap(t -> t.getOutputDirectory().file("starfarer.api-sources.jar")));
            task.getOutputFile().set(project.getLayout().getBuildDirectory().file("starsector/api/starfarer.api-with-sources.jar"));
        });
    }

    private static void configure(TaskProvider<AcquireGame> acquisition, StarsectorGameExtension game,
                                  Scope scope, String description) {
        acquisition.configure(task -> {
            task.setGroup(StarsectorPlugin.GROUP);
            task.setDescription(description);
            task.getVersion().set(game.getVersion());
            task.getPlatform().set(game.getPlatform());
            task.getCatalogUrl().set(game.getCatalogUrl());
            task.getLocalGameDirectory().set(game.getLocalGameDirectory());
            if (scope == Scope.JARS) task.getScope().set(scope);
            else task.getRuntime().set(scope == Scope.RUNTIME);
            task.getOutputDirectory().set(game.getCacheDirectory().dir(game.getVersion().zip(game.getPlatform(),
                    (version, platform) -> version + "/" + platform + "/" + scope.name().toLowerCase(Locale.ROOT))));
        });
    }
}
