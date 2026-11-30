package org.finos.osera.python;

import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Which Python resolvers this machine can run. {@code installPythonTools} puts the pinned pip, uv,
 * pip-compile and Poetry in venvs under {@code build/python} and names them by system property; a
 * resolver that is absent, or another version, is a cell with no answer, so scenarios skip.
 */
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

        /** Whether it writes a lock file that a later run starts from. */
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

    /** Whether the resolver runs at all, and reports the version the scenarios were written against. */
    public static boolean isUsable(Resolver resolver) {
        return VERSIONS.computeIfAbsent(resolver, PythonTools::probeVersion).equals(resolver.version());
    }

    private static String probeVersion(Resolver resolver) {
        String command = command(resolver);
        if (command == null) {
            return "";
        }
        try {
            Process process = new ProcessBuilder(List.of(command, "--version"))
              .redirectErrorStream(true)
              .start();
            process.getOutputStream().close();
            String output = new String(process.getInputStream().readAllBytes()).trim();
            if (!process.waitFor(60, TimeUnit.SECONDS) || process.exitValue() != 0) {
                return "";
            }
            // "pip 26.3 from …", "uv 0.13.9 (…)", "pip-compile, version 7.7.0", "Poetry (version 2.5.2)".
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
