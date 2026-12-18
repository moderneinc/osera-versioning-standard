package org.finos.osera.fixers.python;

import org.finos.osera.fixers.ext.ExternalRemediation;
import org.finos.osera.fixers.ext.RenovateProcess;
import org.finos.osera.providers.python.PythonVersioning;
import org.finos.osera.python.ConstraintStrategy;
import org.finos.osera.python.PythonTools;
import org.finos.osera.python.PythonTools.Resolver;
import org.openrewrite.Recipe;

import java.io.File;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.finos.osera.fixers.ext.ToolProcess.request;

/**
 * Renovate's {@code pep621} manager against a uv project, with lock updates through the uv the TCK
 * pins. Renovate is not told a strategy: its cells run once, as {@code UNCHANGED}, and what it chose
 * to write is in the tool log.
 */
public sealed interface RenovatePython extends PythonRemediator permits RenovatePython.Stock, RenovatePython.Configured {

    /** What this column passes down to Renovate's lookup; the columns differ only in allowedVersions. */
    default Map<String, Object> lookup() {
        return Map.of(
          "rangeStrategy", "auto",
          "separateMajorMinor", true,
          "separateMinorPatch", false,
          "updatePinnedDependencies", true,
          "ignoreUnstable", true,
          "respectLatest", true);
    }

    /** Which versions this column has been told count. Empty when nothing has been configured. */
    String allowedVersions(PythonVersioning versioning);

    @Override
    default Set<ConstraintStrategy> strategies() {
        return Set.of(ConstraintStrategy.UNCHANGED);
    }

    @Override
    default boolean isInstalled() {
        return RenovateProcess.isInstalled();
    }

    @Override
    default Recipe asRecipe(PythonVersioning versioning, String name, String base, ConstraintStrategy strategy) {
        RenovatePython column = this;
        return new ExternalRemediation(new ExternalRemediation.Tool() {
            @Override
            public String name() {
                return column.toString();
            }

            @Override
            public void run(Path directory, List<Path> files) {
                String uv = PythonTools.command(Resolver.UV);
                RenovateProcess.run(directory,
                  uv == null ? Map.of() : Map.of("PATH", Path.of(uv).getParent() + File.pathSeparator + System.getenv("PATH")),
                  request(
                    "dir", directory.toString(),
                    "cacheDir", directory.getParent().resolve("renovate-cache").toString(),
                    "manager", "pep621",
                    "versioning", "pep440",
                    // No registryUrls: Renovate reads the project's [[tool.uv.index]] as uv does.
                    "files", files.stream().filter(file -> file.endsWith("pyproject.toml")).map(Path::toString).toList(),
                    "lookup", column.lookup(),
                    "updateArtifacts", true,
                    "childEnv", Map.of(
                      "UV_PYTHON_DOWNLOADS", "never",
                      "XDG_CONFIG_HOME", directory.getParent().resolve("xdg").toString()),
                    "targets", List.of(request(
                      "packageName", name,
                      "allowedVersions", column.allowedVersions(versioning)))));
            }
        });
    }

    /** Every value is what {@code getOptions()} reports as shipped, so this is a consumer who changed nothing. */
    final class Stock implements RenovatePython {
        @Override
        public String allowedVersions(PythonVersioning versioning) {
            return "";
        }

        @Override
        public String toString() {
            return "Renovate (stock)";
        }
    }

    /** Renovate restricted to the producer's versions, as a consumer would configure it to take backpatches. */
    final class Configured implements RenovatePython {
        @Override
        public String allowedVersions(PythonVersioning versioning) {
            return "/" + versioning.backpatchPattern() + "/";
        }

        @Override
        public String toString() {
            return "Renovate (configured)";
        }
    }
}
