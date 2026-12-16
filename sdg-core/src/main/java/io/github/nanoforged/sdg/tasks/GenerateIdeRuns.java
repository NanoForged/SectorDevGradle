package io.github.nanoforged.sdg.tasks;

import io.github.nanoforged.sdg.internal.Json;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.gradle.api.DefaultTask;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.tasks.*;
import org.gradle.work.DisableCachingByDefault;

@DisableCachingByDefault(because = "Writes project-local IDE configurations")
public abstract class GenerateIdeRuns extends DefaultTask {
    @Input public abstract ListProperty<String> getRunTasks();
    @Internal public abstract DirectoryProperty getProjectDirectory();
    @TaskAction public void generate() throws Exception {
        var root = getProjectDirectory().get().getAsFile().toPath();
        var tasks = new ArrayList<Object>();
        var launches = new ArrayList<Object>();
        for (String task : getRunTasks().get()) {
            Files.createDirectories(root.resolve(".run"));
            Files.writeString(root.resolve(".run/" + task + ".run.xml"), """
                    <component name="ProjectRunConfigurationManager">
                      <configuration default="false" name="SDG %s" type="GradleRunConfiguration" factoryName="Gradle">
                        <ExternalSystemSettings>
                          <option name="externalProjectPath" value="$PROJECT_DIR$" />
                          <option name="externalSystemIdString" value="GRADLE" />
                          <option name="taskNames"><list><option value="%s" /></list></option>
                        </ExternalSystemSettings>
                        <method v="2" />
                      </configuration>
                    </component>
                    """.formatted(task, task));
            tasks.add(Map.of("label", "SDG " + task, "type", "shell", "command", "./gradlew",
                    "windows", Map.of("command", ".\\gradlew.bat"), "args", List.of(task), "problemMatcher", List.of()));
            tasks.add(Map.of("label", "SDG debug " + task, "type", "shell", "command", "./gradlew",
                    "windows", Map.of("command", ".\\gradlew.bat"), "args", List.of(task, "--debug-jvm"), "problemMatcher", List.of()));
            launches.add(Map.of("type", "java", "name", "SDG attach " + task, "request", "attach",
                    "hostName", "localhost", "port", 5005));
        }
        // Separate task files avoid overwriting existing launch.json/tasks.json.
        Json.write(root.resolve(".vscode/sdg.code-workspace"), Map.of(
                "folders", List.of(Map.of("path", "..")),
                "tasks", Map.of("version", "2.0.0", "tasks", tasks),
                "launch", Map.of("version", "0.2.0", "configurations", launches)));
    }
}
