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
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** A throwaway consumer project, resolved by the real tool, so the answer is read out of what it chose or locked. */
public final class PythonProject implements AutoCloseable {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String ANY_SUPPORTED_PYTHON = ">=3.10";
    private static final Pattern REQUIREMENT = Pattern.compile("([A-Za-z0-9][A-Za-z0-9._-]*)(.*)");

    private final Path project;
    private final Resolver tool;
    private final @Nullable PythonVersioning versioning;
    private final @Nullable IndexLayout layout;
    private final String requiresPython;

    private PythonProject(Path project, Resolver tool, @Nullable PythonVersioning versioning, @Nullable IndexLayout layout, String requiresPython) {
        this.project = project;
        this.tool = tool;
        this.versioning = versioning;
        this.layout = layout;
        this.requiresPython = requiresPython;
    }

    /**
     * @return the version {@code resolver} resolves {@code name} to under {@code requirement} (such
     * as {@code ==1.4.1}), or {@code "nothing"} if it resolved none.
     */
    public static String resolve(PythonVersioning versioning, Resolver resolver, IndexLayout layout,
                                 String name, String requirement) {
        return resolve(versioning, resolver, layout, name, Requirements.of(name + requirement), null);
    }

    /** The same, with the resolver told to ignore anything the index dates after {@code cutoff}, which Poetry takes as a whole number of days. */
    public static String resolveUploadedBefore(PythonVersioning versioning, Resolver resolver, IndexLayout layout,
                                               String name, String requirement, Instant cutoff) {
        return resolve(versioning, resolver, layout, name, Requirements.of(name + requirement), cutoff);
    }

    public static String resolve(PythonVersioning versioning, Resolver resolver, IndexLayout layout,
                                 String name, Requirements requirements) {
        return resolve(versioning, resolver, layout, name, requirements, null);
    }

    /** The version of {@code name} that Python 2.7's own pip installs for {@code requirement}, or {@code "nothing"}. */
    public static String installOnPython27(PythonVersioning versioning, IndexLayout layout, String name, String requirement) {
        String python = PythonTools.python27();
        assumeTrue(python != null, "Python 2.7 is not installed");
        return unchecked(() -> {
            try (PythonProject consumer = new PythonProject(Files.createTempDirectory("osera-python"), Resolver.PIP, versioning, layout, ">=2.7")) {
                return consumer.installWithPython27(python, name, requirement);
            }
        });
    }

    /** A project {@code tool} locks, declaring {@code dependency}, kept until closed so it can be locked more than once. */
    public static PythonProject locking(Resolver tool, PythonVersioning versioning, IndexLayout layout, String dependency) {
        return locking(tool, versioning, layout, dependency, ANY_SUPPORTED_PYTHON);
    }

    /**
     * @param dependency     one requirement per line
     * @param requiresPython the Pythons the project supports, which uv and Poetry lock for all at once; pip and
     *                       pip-compile resolve for the Python they run on
     */
    public static PythonProject locking(Resolver tool, PythonVersioning versioning, IndexLayout layout, String dependency, String requiresPython) {
        assumeTrue(tool.locks(), tool + " writes no lock file");
        assumeUsable(tool);
        PythonProject locking = unchecked(() -> new PythonProject(Files.createTempDirectory("osera-python"), tool, versioning, layout, requiresPython));
        locking.require(Requirements.of(dependency));
        return locking;
    }

    /** A uv project made of exactly these files, such as a remediated {@code pyproject.toml} and {@code uv.lock}. */
    public static PythonProject uv(Map<String, String> files) {
        assumeUsable(Resolver.UV);
        return unchecked(() -> {
            PythonProject uv = new PythonProject(Files.createTempDirectory("osera-python"), Resolver.UV, null, null, ANY_SUPPORTED_PYTHON);
            for (Map.Entry<String, String> file : files.entrySet()) {
                Files.writeString(uv.project.resolve(file.getKey()), file.getValue());
            }
            return uv;
        });
    }

    /** Rewrites what the project declares to {@code requirements}, leaving its lock file as it was. */
    public void require(Requirements requirements) {
        if (versioning == null || layout == null) {
            throw new IllegalStateException("A project made of given files has no index to declare against");
        }
        unchecked(() -> {
            switch (tool) {
                case UV -> writeUvProject(versioning, layout, requirements);
                case PIP_COMPILE -> writeRequirementsIn(requirements);
                case POETRY -> writePoetryProject(versioning, layout, requirements);
                case PIP -> throw new IllegalStateException("pip resolves without a project");
            }
            return null;
        });
    }

    public String read(String file) {
        return unchecked(() -> Files.readString(project.resolve(file)));
    }

    /**
     * @return the version the lock file holds for {@code name}, which is what {@code uv sync --locked} or
     * {@code poetry install} installs while the lock matches the project; pip-compile's is {@link #installFromLock}
     */
    public String locked(String name) {
        return single(name, lockedVersions(name));
    }

    /** One version for the whole project: a lock split by environment holds several, and the first says nothing about the rest. */
    private String single(String name, List<String> locked) {
        if (locked.size() != 1) {
            throw new IllegalStateException(lockFile() + " holds " + (locked.isEmpty() ? "no " + name : name + " more than once: " + locked));
        }
        return locked.getFirst();
    }

    /** Every version the lock file holds for {@code name}. */
    public List<String> lockedVersions(String name) {
        String project = Pattern.quote(MockPythonIndex.normalize(name));
        // pip-compile pins with === where a parent asked for ===.
        Pattern entry = Pattern.compile(tool == Resolver.PIP_COMPILE ?
          "(?mi)^" + project + "===?([^\\s\\\\;]+)" :
          "(?m)^\\[\\[package]]\nname = \"" + project + "\"\nversion = \"([^\"]+)\"");
        return entry.matcher(read(lockFile())).results().map(match -> match.group(1)).toList();
    }

    /** Locks, and returns every version held for {@code name}: none if the tool refused. */
    public List<String> lockEvery(String name) {
        return lock(name, null, false, false);
    }

    /** {@link #upgradePackage}, for a lock that may hold several versions of {@code name}. */
    public List<String> upgradeEvery(String name) {
        return lock(name, null, true, false);
    }

    /**
     * Installs the lock as it stands into an environment of the Python this runs on: {@code uv sync --locked},
     * {@code poetry install} or {@code pip install -r requirements.txt}.
     *
     * @return the version of {@code name} installed, or {@code "nothing"} if the lock names no file that Python can use,
     * or leaves the package out for it
     */
    public String install(String name) {
        if (tool == Resolver.PIP_COMPILE) {
            return installFromLock(name, false);
        }
        return unchecked(() -> {
            Outcome outcome = exec(tool == Resolver.UV ? uvCommand("sync", "--locked") : poetryCommand(List.of("install", "--no-cache"), null));
            if (outcome.output().contains("doesn't have a source distribution or wheel for the current platform")
                || outcome.output().contains("Unable to find installation candidates")) {
                return "nothing";
            }
            if (outcome.exitCode() != 0) {
                throw new IllegalStateException(tool + " install failed:\n" + outcome.output());
            }
            Outcome installed = exec(new ProcessBuilder(project.resolve(".venv/bin/python").toString(), "-I", "-c",
              "import importlib.metadata, sys; print(next((d.version for d in importlib.metadata.distributions(name=sys.argv[1])), 'nothing'))", name));
            if (installed.exitCode() != 0) {
                throw new IllegalStateException("Could not read what " + tool + " installed:\n" + installed.output());
            }
            return installed.output().trim();
        });
    }

    /** Locks again, which keeps what an existing lock file holds wherever the tool still prefers it. */
    public String lock(String name) {
        return only(name, lock(name, null, false, false));
    }

    /** {@code uv lock --upgrade-package}, {@code pip-compile -P} or {@code poetry update --lock}, which let {@code name} move. */
    public String upgradePackage(String name) {
        return only(name, lock(name, null, true, false));
    }

    private String only(String name, List<String> locked) {
        return locked.isEmpty() ? "nothing" : single(name, locked);
    }

    /** {@code pip-compile --generate-hashes}, which records the digest of every file it pins. */
    public String lockWithHashes(String name) {
        assumeTrue(tool == Resolver.PIP_COMPILE, tool + " is not measured for hashes");
        return only(name, lock(name, null, false, true));
    }

    /** What {@code pip install -r requirements.txt} installs from the lock pip-compile wrote, with {@code --require-hashes} if asked. */
    public String installFromLock(String name, boolean requireHashes) {
        assumeTrue(tool == Resolver.PIP_COMPILE, tool + " is not installed from its lock file by pip");
        List<String> arguments = requireHashes ? List.of("--require-hashes", "-r", "requirements.txt") : List.of("-r", "requirements.txt");
        return unchecked(() -> pipInstall(name, arguments));
    }

    /** @return whether the tool's own check accepts the lock file as up to date */
    public boolean lockCheck() {
        assumeTrue(tool != Resolver.PIP_COMPILE, "pip-compile has no check mode");
        Outcome outcome = unchecked(() -> exec(tool == Resolver.UV ? uvCommand("lock", "--check") : poetryCommand(List.of("check", "--lock"), null)));
        if (outcome.exitCode() == 0) {
            return true;
        }
        if (outcome.output().contains("needs to be updated, but `--check` was provided")
            || outcome.output().contains("changed significantly since poetry.lock was last generated")) {
            return false;
        }
        throw new IllegalStateException(tool + " lock check failed:\n" + outcome.output());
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
            try (PythonProject consumer = new PythonProject(Files.createTempDirectory("osera-python"), resolver, versioning, layout, ANY_SUPPORTED_PYTHON)) {
                if (resolver == Resolver.PIP) {
                    return consumer.resolveWithPip(name, requirements, uploadedBefore);
                }
                consumer.require(requirements);
                return consumer.only(name, consumer.lock(name, uploadedBefore, false, false));
            }
        });
    }

    private String resolveWithPip(String name, Requirements requirements, @Nullable Instant uploadedBefore) throws IOException, InterruptedException {
        Files.writeString(project.resolve("requirements.txt"), requirements.dependency() + "\n");
        List<String> arguments = new ArrayList<>();
        if (requirements.constraint() != null) {
            Files.writeString(project.resolve("constraints.txt"), requirements.constraint() + "\n");
            arguments.addAll(List.of("-c", "constraints.txt"));
        }
        if (uploadedBefore != null) {
            arguments.addAll(List.of("--uploaded-prior-to", uploadedBefore.toString()));
        }
        arguments.addAll(List.of("-r", "requirements.txt"));
        return pipInstall(name, arguments);
    }

    /** {@code pip install --dry-run}, read back from its report. */
    private String pipInstall(String name, List<String> arguments) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>(List.of(
          PythonTools.command(Resolver.PIP), "install",
          "--dry-run", "--ignore-installed", "--report", "report.json",
          "--disable-pip-version-check", "--no-cache-dir",
          "--trusted-host", "127.0.0.1"));
        command.addAll(indexLayout().pipArguments(indexedVersioning()));
        command.addAll(arguments);
        if (succeeded(pipEnvironment(new ProcessBuilder(command)), "pip install", name) == null) {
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

    // That pip has neither --dry-run nor --report, so it installs into a directory of the project's own.
    private String installWithPython27(String python, String name, String requirement) throws IOException, InterruptedException {
        Path installed = project.resolve("installed");
        List<String> command = new ArrayList<>(List.of(python, "-m", "pip", "install",
          "--target", installed.toString(),
          "--disable-pip-version-check", "--no-cache-dir",
          "--trusted-host", "127.0.0.1"));
        command.addAll(indexLayout().pipArguments(indexedVersioning()));
        command.add(name + requirement);
        if (succeeded(pipEnvironment(new ProcessBuilder(command)), "pip install on Python 2.7", name) == null) {
            return "nothing";
        }
        try (Stream<Path> files = Files.list(installed)) {
            Path metadata = files.filter(file -> file.toString().endsWith(".dist-info")).findFirst().orElseThrow().resolve("METADATA");
            return Files.readAllLines(metadata).stream()
              .filter(line -> line.startsWith("Version: "))
              .findFirst().orElseThrow().substring("Version: ".length());
        }
    }

    private List<String> lock(String name, @Nullable Instant uploadedBefore, boolean upgrade, boolean hashes) {
        return unchecked(() -> {
            ProcessBuilder builder = switch (tool) {
                case UV -> {
                    List<String> arguments = new ArrayList<>();
                    if (uploadedBefore != null) {
                        arguments.addAll(List.of("--exclude-newer", uploadedBefore.toString()));
                    }
                    if (upgrade) {
                        arguments.addAll(List.of("--upgrade-package", name));
                    }
                    yield uvCommand("lock", arguments.toArray(String[]::new));
                }
                case PIP_COMPILE -> pipCompileCommand(name, uploadedBefore, upgrade, hashes);
                case POETRY -> poetryCommand(upgrade ? List.of("update", "--lock", "--no-cache", name) : List.of("lock", "--no-cache"), uploadedBefore);
                case PIP -> throw new IllegalStateException("pip writes no lock file");
            };
            String output = succeeded(builder, tool + " lock", name);
            if (output == null) {
                return List.of();
            }
            List<String> locked = lockedVersions(name);
            if (!locked.isEmpty()) {
                return locked;
            }
            // Poetry drops a parent's requirement it cannot parse, with this warning, and locks without it.
            if (tool == Resolver.POETRY && Pattern.compile("Invalid requirement \\(" + Pattern.quote(MockPythonIndex.normalize(name)) + "(?![\\w-])")
              .matcher(output).find()) {
                return List.of();
            }
            throw new IllegalStateException(lockFile() + " holds no " + name + ":\n" + output);
        });
    }

    private String lockFile() {
        return switch (tool) {
            case UV -> "uv.lock";
            case POETRY -> "poetry.lock";
            case PIP_COMPILE -> "requirements.txt";
            case PIP -> throw new IllegalStateException("pip writes no lock file");
        };
    }

    private PythonVersioning indexedVersioning() {
        if (versioning == null) {
            throw new IllegalStateException("A project made of given files has no index");
        }
        return versioning;
    }

    private IndexLayout indexLayout() {
        if (layout == null) {
            throw new IllegalStateException("A project made of given files has no index");
        }
        return layout;
    }

    private void writeRequirementsIn(Requirements requirements) throws IOException {
        String in = requirements.dependency() + "\n";
        if (requirements.constraint() != null) {
            Files.writeString(project.resolve("constraints.txt"), requirements.constraint() + "\n");
            in += "-c constraints.txt\n";
        }
        Files.writeString(project.resolve("requirements.in"), in);
    }

    // Poetry has no constraint file: a constraint becomes a direct dependency, joined to a declaration of the same package.
    private void writePoetryProject(PythonVersioning versioning, IndexLayout layout, Requirements requirements) throws IOException {
        List<String> dependencies = new ArrayList<>(requirements.dependency().lines().toList());
        if (requirements.constraint() != null) {
            Matcher declared = REQUIREMENT.matcher(requirements.dependency());
            Matcher constraint = REQUIREMENT.matcher(requirements.constraint());
            if (!declared.matches() || !constraint.matches()) {
                throw new IllegalArgumentException("Not a requirement: " + requirements);
            }
            if (MockPythonIndex.normalize(declared.group(1)).equals(MockPythonIndex.normalize(constraint.group(1)))) {
                dependencies.set(0, declared.group(2).isEmpty() ? requirements.constraint() : requirements.dependency() + "," + constraint.group(2));
            } else {
                dependencies.add(requirements.constraint());
            }
        }
        //language=TOML
        String pyproject = """
          [project]
          name = "consumer"
          version = "1.0.0"
          requires-python = "%s"
          dependencies = [%s]

          [tool.poetry]
          package-mode = false

          %s""".formatted(requiresPython, quoted(dependencies),
          layout.poetrySources(versioning));
        Files.writeString(project.resolve("pyproject.toml"), pyproject);
    }

    private ProcessBuilder pipCompileCommand(String name, @Nullable Instant uploadedBefore, boolean upgrade, boolean hashes) throws IOException {
        Path cache = Files.createTempDirectory(project, "cache");
        List<String> command = new ArrayList<>(List.of(PythonTools.command(Resolver.PIP_COMPILE),
          "--quiet", "--no-header", "--strip-extras", "--no-emit-index-url", "--no-emit-trusted-host",
          "--cache-dir", cache.toString(), "--trusted-host", "127.0.0.1", "--pip-args", "--no-cache-dir"));
        command.addAll(indexLayout().pipArguments(indexedVersioning()));
        if (uploadedBefore != null) {
            command.addAll(List.of("--uploaded-prior-to", uploadedBefore.toString()));
        }
        if (upgrade) {
            command.addAll(List.of("--upgrade-package", name));
        }
        if (hashes) {
            command.add("--generate-hashes");
        }
        command.addAll(List.of("requirements.in", "--output-file", "requirements.txt"));
        return pipEnvironment(new ProcessBuilder(command));
    }

    private static ProcessBuilder pipEnvironment(ProcessBuilder builder) {
        Map<String, String> env = builder.environment();
        env.keySet().removeIf(key -> key.startsWith("PIP_"));
        env.put("PIP_CONFIG_FILE", File.separatorChar == '/' ? "/dev/null" : "NUL");
        return builder;
    }

    private ProcessBuilder poetryCommand(List<String> arguments, @Nullable Instant uploadedBefore) throws IOException {
        List<String> command = new ArrayList<>(List.of(PythonTools.command(Resolver.POETRY), "--no-interaction", "--no-ansi"));
        command.addAll(arguments);
        ProcessBuilder builder = new ProcessBuilder(command);
        Map<String, String> env = builder.environment();
        env.keySet().removeIf(key -> key.startsWith("POETRY_") || key.equals("VIRTUAL_ENV"));
        env.put("POETRY_VIRTUALENVS_IN_PROJECT", "true");
        env.put("POETRY_CONFIG_DIR", Files.createDirectories(project.resolve("poetry/config")).toString());
        env.put("POETRY_CACHE_DIR", Files.createDirectories(project.resolve("poetry/cache")).toString());
        env.put("POETRY_DATA_DIR", Files.createDirectories(project.resolve("poetry/data")).toString());
        // Without it Poetry asks the system keyring for credentials to every source, which on macOS can prompt.
        env.put("PYTHON_KEYRING_BACKEND", "keyring.backends.null.Keyring");
        if (uploadedBefore != null) {
            // Poetry counts the age in whole days back from now.
            env.put("POETRY_SOLVER_MIN_RELEASE_AGE", Long.toString(Math.max(1, Duration.between(uploadedBefore, Instant.now()).toDays())));
        }
        return builder;
    }

    private void writeUvProject(PythonVersioning versioning, IndexLayout layout, Requirements requirements) throws IOException {
        //language=TOML
        String pyproject = """
          [project]
          name = "consumer"
          version = "1.0.0"
          requires-python = "%s"
          dependencies = [%s]

          [tool.uv]
          package = false
          %s%s
          %s""".formatted(requiresPython, quoted(requirements.dependency().lines().toList()),
          tableEntry("constraint-dependencies", requirements.constraint()),
          tableEntry("override-dependencies", requirements.override()), layout.uvIndexes(versioning));
        Files.writeString(project.resolve("pyproject.toml"), pyproject);
    }

    private ProcessBuilder uvCommand(String subcommand, String... arguments) throws IOException {
        String uv = PythonTools.command(Resolver.UV);
        List<String> command = new ArrayList<>(List.of(uv, "--no-cache", subcommand,
          "--python", Path.of(uv).resolveSibling("python").toString()));
        command.addAll(List.of(arguments));
        ProcessBuilder builder = new ProcessBuilder(command);
        Map<String, String> env = builder.environment();
        env.keySet().removeIf(key -> key.startsWith("UV_") || key.equals("VIRTUAL_ENV"));
        // Not --no-config, which would also skip this project's [[tool.uv.index]]; an empty config
        // home keeps the developer's own uv.toml out instead.
        env.put("XDG_CONFIG_HOME", Files.createDirectories(project.resolve("xdg")).toString());
        env.put("UV_PYTHON_DOWNLOADS", "never");
        return builder;
    }

    private static String quoted(List<String> requirements) {
        return requirements.stream().map(requirement -> '"' + requirement + '"').collect(Collectors.joining(", "));
    }

    /** Absent rather than empty, so a remediation tool faces the project a consumer would have written. */
    private static String tableEntry(String key, @Nullable String requirement) {
        return requirement == null ? "" : key + " = [" + quoted(requirement.lines().toList()) + "]\n";
    }

    /** @return what the resolver printed, or null if it refused {@code name}; throws on any other failure. */
    private @Nullable String succeeded(ProcessBuilder builder, String what, String name) throws IOException, InterruptedException {
        Outcome outcome = exec(builder);
        if (outcome.exitCode() == 0) {
            return outcome.output();
        }
        // A resolver that considered the versions and took none of them is an answer, not a failure.
        if (refused(outcome.output(), name)) {
            return null;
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
                                 || output.contains("Could not find a version that matches")
                                 || output.contains("requirements are unsatisfiable")
                                 || output.contains("version solving failed");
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
