package org.finos.osera.python;

import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The Python resolvers {@code installPythonTools} installed. One that is absent, or another version, is a cell with no answer, so scenarios skip. */
public final class PythonTools {

    public enum Resolver {
        PIP("osera.python.pip"),
        UV("osera.python.uv"),
        PIP_COMPILE("osera.python.pip-compile"),
        POETRY("osera.python.poetry");

        private final String property;

        Resolver(String property) {
            this.property = property;
        }

        /** Whether this resolver has somewhere to write {@code strategy}: only uv has overrides. */
        public boolean accepts(ConstraintStrategy strategy) {
            return this == UV || !strategy.isOverride();
        }

        public boolean locks() {
            return this != PIP;
        }

        /** The version the build installs, which a resolver found on this machine has to report. */
        public @Nullable String version() {
            return System.getProperty(property + ".version");
        }
    }

    private static final Map<Resolver, String> VERSIONS = new ConcurrentHashMap<>();

    private PythonTools() {
    }

    /** The executable for {@code resolver}, or null when the build found no usable Python. */
    public static @Nullable String command(Resolver resolver) {
        return System.getProperty(resolver.property);
    }

    /** A Python 2.7 that has pip, or null when the build found none. */
    public static @Nullable String python27() {
        return System.getProperty("osera.python27");
    }

    /** Whether the resolver runs at all, and reports the version the scenarios were written against. */
    public static boolean isUsable(Resolver resolver) {
        return VERSIONS.computeIfAbsent(resolver, PythonTools::probeVersion).equals(resolver.version());
    }

    /** The {@code minor} of the {@code 3.minor} every resolver here runs on, and so resolves and installs for. */
    public static int pythonMinor() {
        String python = Path.of(Objects.requireNonNull(command(Resolver.PIP), "no usable Python")).resolveSibling("python").toString();
        return Integer.parseInt(reportedVersion(python).split("\\.")[1]);
    }

    private static String probeVersion(Resolver resolver) {
        String command = command(resolver);
        return command == null ? "" : reportedVersion(command);
    }

    private static String reportedVersion(String command) {
        try {
            Path log = Files.createTempFile("osera-python", ".log");
            log.toFile().deleteOnExit();
            Process process = new ProcessBuilder(List.of(command, "--version"))
              .redirectErrorStream(true)
              .redirectOutput(log.toFile())
              .start();
            process.getOutputStream().close();
            if (!process.waitFor(60, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return "";
            }
            String output = Files.readString(log);
            if (process.exitValue() != 0) {
                return "";
            }
            // "pip 26.3 from …", "uv 0.13.9 (…)", "pip-compile, version 7.7.0", "Poetry (version 2.5.2)", "Python 3.14.7".
            Matcher version = Pattern.compile("\\d+(?:\\.\\d+)+").matcher(output);
            return version.find() ? version.group() : "";
        } catch (IOException e) {
            return "";
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "";
        }
    }
}
