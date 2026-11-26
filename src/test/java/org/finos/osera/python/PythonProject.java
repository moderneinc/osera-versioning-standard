package org.finos.osera.python;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.finos.osera.providers.python.PythonVersioning;
import org.finos.osera.python.ConstraintStrategy.Requirements;
import org.finos.osera.python.PythonTools.Resolver;
import org.jspecify.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** A throwaway consumer project, resolved by the real tool, so the answer is read out of what it chose. */
public final class PythonProject implements AutoCloseable {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final Path project;

    private PythonProject(Path project) {
        this.project = project;
    }

    /**
     * @return the version {@code resolver} resolves {@code name} to under {@code requirement} (such
     * as {@code ==1.4.1}), or {@code "nothing"} if it resolved none.
     */
    public static String resolve(PythonVersioning versioning, Resolver resolver, IndexLayout layout,
                                 String name, String requirement) {
        return resolve(versioning, resolver, layout, name, Requirements.of(name + requirement), null);
    }

    /** The same, with the resolver told to ignore anything the index dates after {@code cutoff}. */
    public static String resolveUploadedBefore(PythonVersioning versioning, Resolver resolver, IndexLayout layout,
                                               String name, String requirement, Instant cutoff) {
        return resolve(versioning, resolver, layout, name, Requirements.of(name + requirement), cutoff);
    }

    public static String resolve(PythonVersioning versioning, Resolver resolver, IndexLayout layout,
                                 String name, Requirements requirements) {
        return resolve(versioning, resolver, layout, name, requirements, null);
    }

    /** A uv project declaring {@code dependency}, kept until closed so it can be locked more than once. */
    public static PythonProject uv(PythonVersioning versioning, IndexLayout layout, String dependency) {
        PythonProject uv = uv(Map.of());
        uv.require(versioning, layout, Requirements.of(dependency));
        return uv;
    }

    /** A uv project made of exactly these files, such as a remediated {@code pyproject.toml} and {@code uv.lock}. */
    public static PythonProject uv(Map<String, String> files) {
        assumeUsable(Resolver.UV);
        return unchecked(() -> {
            PythonProject uv = new PythonProject(Files.createTempDirectory("osera-python"));
            for (Map.Entry<String, String> file : files.entrySet()) {
                Files.writeString(uv.project.resolve(file.getKey()), file.getValue());
            }
            return uv;
        });
    }

    /** Rewrites {@code pyproject.toml} to {@code requirements}, leaving {@code uv.lock} as it was. */
    public void require(PythonVersioning versioning, IndexLayout layout, Requirements requirements) {
        unchecked(() -> {
            writeUvProject(versioning, layout, requirements);
            return null;
        });
    }

    public String read(String file) {
        return unchecked(() -> Files.readString(project.resolve(file)));
    }

    /** @return the version {@code uv.lock} holds for {@code name}, which is what {@code uv sync --locked} installs while the lock matches the project */
    public String locked(String name) {
        Matcher locked = Pattern.compile("name = \"" + Pattern.quote(MockPythonIndex.normalize(name)) + "\"\nversion = \"([^\"]+)\"")
          .matcher(read("uv.lock"));
        if (!locked.find()) {
            throw new IllegalStateException("uv.lock holds no " + name);
        }
        return locked.group(1);
    }

    /** {@code uv lock}, which keeps what an existing {@code uv.lock} holds wherever it still satisfies the project. */
    public String lock(String name, String... arguments) {
        return unchecked(() -> succeeded(uvCommand(arguments), "uv lock", name)) ? locked(name) : "nothing";
    }

    /** {@code uv lock --upgrade-package}, which lets {@code name} move. */
    public String upgradePackage(String name) {
        return lock(name, "--upgrade-package", name);
    }

    /** @return whether {@code uv lock --check} accepts the lock file as up to date */
    public boolean lockCheck() {
        Outcome outcome = unchecked(() -> exec(uvCommand("--check")));
        if (outcome.exitCode() == 0) {
            return true;
        }
        if (outcome.output().contains("needs to be updated, but `--check` was provided")) {
            return false;
        }
        throw new IllegalStateException("uv lock --check failed:\n" + outcome.output());
    }

    @Override
    public void close() {
        deleteRecursively(project);
    }

    private static void assumeUsable(Resolver resolver) {
        assumeTrue(PythonTools.isUsable(resolver), resolver + " " + resolver.version() + " is not installed under build/python");
    }

    private static String resolve(PythonVersioning versioning, Resolver resolver, IndexLayout layout,
                                  String name, Requirements requirements, @Nullable Instant uploadedBefore) {
        assumeUsable(resolver);
        return unchecked(() -> {
            try (PythonProject consumer = new PythonProject(Files.createTempDirectory("osera-python"))) {
                return switch (resolver) {
                    case PIP -> consumer.resolveWithPip(versioning, layout, name, requirements, uploadedBefore);
                    case UV -> consumer.resolveWithUv(versioning, layout, name, requirements, uploadedBefore);
                };
            }
        });
    }

    private String resolveWithPip(PythonVersioning versioning, IndexLayout layout, String name,
                                  Requirements requirements, @Nullable Instant uploadedBefore) throws IOException, InterruptedException {
        Files.writeString(project.resolve("requirements.txt"), requirements.dependency() + "\n");
        List<String> command = new ArrayList<>(List.of(
          PythonTools.command(Resolver.PIP), "install",
          "--dry-run", "--ignore-installed", "--report", "report.json",
          "--disable-pip-version-check", "--no-cache-dir",
          "--trusted-host", "127.0.0.1"));
        command.addAll(layout.pipArguments(versioning));
        if (requirements.constraint() != null) {
            Files.writeString(project.resolve("constraints.txt"), requirements.constraint() + "\n");
            command.addAll(List.of("-c", "constraints.txt"));
        }
        if (uploadedBefore != null) {
            command.addAll(List.of("--uploaded-prior-to", uploadedBefore.toString()));
        }
        command.addAll(List.of("-r", "requirements.txt"));

        ProcessBuilder builder = new ProcessBuilder(command);
        Map<String, String> env = builder.environment();
        env.keySet().removeIf(key -> key.startsWith("PIP_"));
        env.put("PIP_CONFIG_FILE", File.separatorChar == '/' ? "/dev/null" : "NUL");
        if (!succeeded(builder, "pip install", name)) {
            return "nothing";
        }
        for (JsonNode install : JSON.readTree(project.resolve("report.json").toFile()).path("install")) {
            JsonNode metadata = install.path("metadata");
            if (MockPythonIndex.normalize(metadata.path("name").asText()).equals(MockPythonIndex.normalize(name))) {
                return metadata.path("version").asText();
            }
        }
        throw new IllegalStateException("pip succeeded but its report installs no " + name);
    }

    private String resolveWithUv(PythonVersioning versioning, IndexLayout layout, String name,
                                 Requirements requirements, @Nullable Instant uploadedBefore) throws IOException, InterruptedException {
        writeUvProject(versioning, layout, requirements);
        return uploadedBefore == null ? lock(name) : lock(name, "--exclude-newer", uploadedBefore.toString());
    }

    private void writeUvProject(PythonVersioning versioning, IndexLayout layout, Requirements requirements) throws IOException {
        //language=TOML
        String pyproject = """
          [project]
          name = "consumer"
          version = "1.0.0"
          requires-python = ">=3.10"
          dependencies = ["%s"]

          [tool.uv]
          package = false
          %s%s
          %s""".formatted(requirements.dependency(),
          tableEntry("constraint-dependencies", requirements.constraint()),
          tableEntry("override-dependencies", requirements.override()), layout.uvIndexes(versioning));
        Files.writeString(project.resolve("pyproject.toml"), pyproject);
    }

    private ProcessBuilder uvCommand(String... arguments) throws IOException {
        String uv = PythonTools.command(Resolver.UV);
        List<String> command = new ArrayList<>(List.of(uv, "--no-cache", "lock",
          "--python", Path.of(uv).resolveSibling("python").toString()));
        command.addAll(List.of(arguments));
        ProcessBuilder builder = new ProcessBuilder(command);
        Map<String, String> env = builder.environment();
        env.keySet().removeIf(key -> key.startsWith("UV_"));
        // Not --no-config, which would also skip this project's [[tool.uv.index]]; an empty config
        // home keeps the developer's own uv.toml out instead.
        env.put("XDG_CONFIG_HOME", Files.createDirectories(project.resolve("xdg")).toString());
        env.put("UV_PYTHON_DOWNLOADS", "never");
        return builder;
    }

    /** Absent rather than empty, so a remediation tool faces the project a consumer would have written. */
    private static String tableEntry(String key, @Nullable String requirement) {
        return requirement == null ? "" : key + " = [\"" + requirement + "\"]\n";
    }

    /** @return false if the resolver refused {@code name}; throws on any other failure. */
    private boolean succeeded(ProcessBuilder builder, String what, String name) throws IOException, InterruptedException {
        Outcome outcome = exec(builder);
        if (outcome.exitCode() == 0) {
            return true;
        }
        // A resolver that considered the versions and took none of them is an answer, not a failure.
        if (refused(outcome.output(), name)) {
            return false;
        }
        throw new IllegalStateException(what + " failed:\n" + outcome.output());
    }

    private record Outcome(int exitCode, String output) {
    }

    private Outcome exec(ProcessBuilder builder) throws IOException, InterruptedException {
        // Output goes to a file: reading the pipe would block until exit and the timeout never fire.
        Path log = Files.createTempFile(project, "process", ".log");
        Process process = builder.directory(project.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        process.getOutputStream().close();
        if (!process.waitFor(300, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new IllegalStateException(String.join(" ", builder.command()) + " did not finish");
        }
        return new Outcome(process.exitValue(), Files.readString(log));
    }

    /** A refusal about {@code name}, as opposed to one caused by an unreachable index or another package. */
    private static boolean refused(String output, String name) {
        boolean unreachable = output.contains("Connection refused")
                              || output.contains("Max retries exceeded")
                              || output.contains("Could not fetch URL")
                              || output.contains("error sending request");
        boolean resolverSaidNo = output.contains("ResolutionImpossible")
                                 || output.contains("No matching distribution found")
                                 || output.contains("Could not find a version that satisfies")
                                 || output.contains("requirements are unsatisfiable");
        return resolverSaidNo && !unreachable && Pattern.compile("(?<![\\w-])" + Pattern.quote(MockPythonIndex.normalize(name)) + "(?![\\w-])")
          .matcher(MockPythonIndex.normalize(output)).find();
    }

    private interface Io<T> {
        T run() throws IOException, InterruptedException;
    }

    private static <T> T unchecked(Io<T> io) {
        try {
            return io.run();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    static void deleteRecursively(Path directory) {
        try (Stream<Path> paths = Files.walk(directory)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> unchecked(() -> Files.deleteIfExists(path)));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
