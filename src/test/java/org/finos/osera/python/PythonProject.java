package org.finos.osera.python;

import org.finos.osera.providers.python.PythonVersioning;
import org.finos.osera.python.ConstraintStrategy.Requirements;
import org.finos.osera.python.PythonTools.Resolver;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** A throwaway consumer project, resolved by the real tool, so the answer is read out of what it chose or locked. */
abstract class PythonProject implements AutoCloseable {

    static final String ANY_SUPPORTED_PYTHON = ">=3.10";

    final Path directory;
    final PythonVersioning versioning;
    final IndexLayout layout;

    PythonProject(PythonVersioning versioning, IndexLayout layout) {
        this.directory = unchecked(() -> Files.createTempDirectory("osera-python"));
        this.versioning = versioning;
        this.layout = layout;
    }

    /**
     * @return the version {@code resolver} resolves {@code name} to under {@code requirement} (such
     * as {@code ==1.4.1}), or {@code "nothing"} if it resolved none.
     */
    static String resolve(PythonVersioning versioning, Resolver resolver, IndexLayout layout,
                                 String name, String requirement) {
        return resolve(versioning, resolver, layout, name, Requirements.of(name + requirement), null);
    }

    /** The same, with the resolver told to ignore anything the index dates after {@code cutoff}, which Poetry takes as a whole number of days. */
    static String resolveUploadedBefore(PythonVersioning versioning, Resolver resolver, IndexLayout layout,
                                               String name, String requirement, Instant cutoff) {
        return resolve(versioning, resolver, layout, name, Requirements.of(name + requirement), cutoff);
    }

    static String resolve(PythonVersioning versioning, Resolver resolver, IndexLayout layout,
                                 String name, Requirements requirements) {
        return resolve(versioning, resolver, layout, name, requirements, null);
    }

    private static String resolve(PythonVersioning versioning, Resolver resolver, IndexLayout layout,
                                  String name, Requirements requirements, @Nullable Instant uploadedBefore) {
        assumeUsable(resolver);
        try (PythonProject consumer = resolver == Resolver.PIP ? new PipProject(versioning, layout) :
          LockedProject.of(resolver, versioning, layout, ANY_SUPPORTED_PYTHON)) {
            List<String> resolved = consumer.resolve(name, requirements, uploadedBefore);
            if (resolved.size() > 1) {
                throw new IllegalStateException(resolver + " resolved " + name + " more than once: " + resolved);
            }
            return resolved.isEmpty() ? "nothing" : resolved.getFirst();
        }
    }

    /** @return every version resolved: none if the tool refused */
    abstract List<String> resolve(String name, Requirements requirements, @Nullable Instant uploadedBefore);

    static void assumeUsable(Resolver resolver) {
        assumeTrue(PythonTools.isUsable(resolver), resolver + " " + resolver.version() + " is not installed under build/python");
    }

    void write(String file, String content) {
        unchecked(() -> Files.writeString(directory.resolve(file), content));
    }

    String read(String file) {
        return unchecked(() -> Files.readString(directory.resolve(file)));
    }

    String subdirectory(String name) {
        return unchecked(() -> Files.createDirectories(directory.resolve(name))).toString();
    }

    @Override
    public void close() {
        deleteRecursively(directory);
    }

    /** @return what the resolver printed, or null if it refused {@code name}; throws on any other failure. */
    @Nullable String succeeded(ProcessBuilder builder, String what, String name) {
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

    record Outcome(int exitCode, String output) {
    }

    Outcome exec(ProcessBuilder builder) {
        return unchecked(() -> {
            // Output goes to a file: reading the pipe would block until exit and the timeout never fire.
            Path log = Files.createTempFile(directory, "process", ".log");
            Process process = builder.directory(directory.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
            process.getOutputStream().close();
            if (!process.waitFor(300, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                throw new IllegalStateException(String.join(" ", builder.command()) + " did not finish");
            }
            return new Outcome(process.exitValue(), Files.readString(log));
        });
    }

    // A refusal about name, as opposed to one caused by an unreachable index or another package.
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

    interface Io<T> {
        T run() throws IOException, InterruptedException;
    }

    static <T> T unchecked(Io<T> io) {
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
