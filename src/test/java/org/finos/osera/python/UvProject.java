package org.finos.osera.python;

import org.finos.osera.providers.python.PythonVersioning;
import org.finos.osera.python.ConstraintStrategy.Requirements;
import org.finos.osera.python.PythonTools.Resolver;
import org.jspecify.annotations.Nullable;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

final class UvProject extends LockedProject {

    private final String requiresPython;

    UvProject(PythonVersioning versioning, IndexLayout layout, String requiresPython) {
        super(versioning, layout);
        this.requiresPython = requiresPython;
    }

    /** A project made of exactly these files, such as a remediated {@code pyproject.toml} and {@code uv.lock}. */
    static UvProject of(PythonVersioning versioning, IndexLayout layout, Map<String, String> files) {
        assumeUsable(Resolver.UV);
        UvProject uv = new UvProject(versioning, layout, ANY_SUPPORTED_PYTHON);
        files.forEach(uv::write);
        return uv;
    }

    @Override
    void require(Requirements requirements) {
        //language=TOML
        write("pyproject.toml", """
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
          tableEntry("override-dependencies", requirements.override()), layout.uvIndexes(versioning)));
    }

    @Override
    String lockFile() {
        return "uv.lock";
    }

    @Override
    ProcessBuilder lockCommand(@Nullable Instant uploadedBefore) {
        return uploadedBefore == null ? command("lock") : command("lock", "--exclude-newer", uploadedBefore.toString());
    }

    @Override
    ProcessBuilder upgradeCommand(String name) {
        return command("lock", "--upgrade-package", name);
    }

    @Override
    String install(String name) {
        return installIntoEnvironment(command("sync", "--locked"), name);
    }

    @Override
    boolean lockCheck() {
        return passes(command("lock", "--check"), "needs to be updated, but `--check` was provided", "requirements are unsatisfiable");
    }

    private ProcessBuilder command(String subcommand, String... arguments) {
        String uv = PythonTools.command(Resolver.UV);
        List<String> command = new ArrayList<>(List.of(uv, "--no-cache", subcommand,
          "--python", Path.of(uv).resolveSibling("python").toString()));
        command.addAll(List.of(arguments));
        ProcessBuilder builder = new ProcessBuilder(command);
        Map<String, String> env = builder.environment();
        env.keySet().removeIf(key -> key.startsWith("UV_") || key.equals("VIRTUAL_ENV"));
        // Not --no-config, which would also skip this project's [[tool.uv.index]]; an empty config
        // home keeps the developer's own uv.toml out instead.
        env.put("XDG_CONFIG_HOME", subdirectory("xdg"));
        env.put("UV_PYTHON_DOWNLOADS", "never");
        return builder;
    }

    // Absent rather than empty, so a remediation tool faces the project a consumer would have written.
    private static String tableEntry(String key, @Nullable String requirement) {
        return requirement == null ? "" : key + " = [" + quoted(requirement.lines().toList()) + "]\n";
    }
}
