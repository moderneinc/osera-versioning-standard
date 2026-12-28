package org.finos.osera.python;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.finos.osera.providers.python.PythonVersioning;
import org.finos.osera.python.ConstraintStrategy.Requirements;
import org.finos.osera.python.PythonTools.Resolver;
import org.jspecify.annotations.Nullable;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

final class PipProject extends PythonProject {

    private static final ObjectMapper JSON = new ObjectMapper();

    PipProject(PythonVersioning versioning, IndexLayout layout) {
        super(versioning, layout);
    }

    static String installOnPython27(PythonVersioning versioning, IndexLayout layout, String name, String requirement) {
        String python = PythonTools.python27();
        assumeTrue(python != null, "Python 2.7 is not installed");
        try (PipProject consumer = new PipProject(versioning, layout)) {
            return consumer.installWithPython27(python, name, requirement);
        }
    }

    @Override
    List<String> resolve(String name, Requirements requirements, @Nullable Instant uploadedBefore) {
        write("requirements.txt", requirements.dependency() + "\n");
        List<String> arguments = new ArrayList<>();
        if (requirements.constraint() != null) {
            write("constraints.txt", requirements.constraint() + "\n");
            arguments.addAll(List.of("-c", "constraints.txt"));
        }
        if (uploadedBefore != null) {
            arguments.addAll(List.of("--uploaded-prior-to", uploadedBefore.toString()));
        }
        arguments.addAll(List.of("-r", "requirements.txt"));
        String installed = dryRun(this, name, arguments);
        return installed == null ? List.of() : List.of(installed);
    }

    /** @return the version pip would install, or null if it refused */
    static @Nullable String dryRun(PythonProject project, String name, List<String> arguments) {
        List<String> command = new ArrayList<>(List.of(
          PythonTools.command(Resolver.PIP), "install",
          "--dry-run", "--ignore-installed", "--report", "report.json",
          "--disable-pip-version-check", "--no-cache-dir",
          "--trusted-host", "127.0.0.1"));
        command.addAll(project.layout.pipArguments(project.versioning));
        command.addAll(arguments);
        if (project.succeeded(environment(new ProcessBuilder(command)), "pip install", name) == null) {
            return null;
        }
        JsonNode report = unchecked(() -> JSON.readTree(project.read("report.json")));
        for (JsonNode install : report.path("install")) {
            JsonNode metadata = install.path("metadata");
            if (MockPythonIndex.normalize(metadata.path("name").asText()).equals(MockPythonIndex.normalize(name))) {
                return metadata.path("version").asText();
            }
        }
        throw new IllegalStateException("pip succeeded but its report installs no " + name);
    }

    static ProcessBuilder environment(ProcessBuilder builder) {
        Map<String, String> env = builder.environment();
        env.keySet().removeIf(key -> key.startsWith("PIP_"));
        env.put("PIP_CONFIG_FILE", "/dev/null");
        return builder;
    }

    // That pip has neither --dry-run nor --report, so it installs into a directory of the project's own.
    private String installWithPython27(String python, String name, String requirement) {
        Path installed = directory.resolve("installed");
        List<String> command = new ArrayList<>(List.of(python, "-m", "pip", "install",
          "--target", installed.toString(),
          "--disable-pip-version-check", "--no-cache-dir",
          "--trusted-host", "127.0.0.1"));
        command.addAll(layout.pipArguments(versioning));
        command.add(name + requirement);
        if (succeeded(environment(new ProcessBuilder(command)), "pip install on Python 2.7", name) == null) {
            return "nothing";
        }
        return unchecked(() -> {
            try (Stream<Path> files = Files.list(installed)) {
                Path metadata = files.filter(file -> file.toString().endsWith(".dist-info")).findFirst().orElseThrow().resolve("METADATA");
                return Files.readAllLines(metadata).stream()
                  .filter(line -> line.startsWith("Version: "))
                  .findFirst().orElseThrow().substring("Version: ".length());
            }
        });
    }
}
