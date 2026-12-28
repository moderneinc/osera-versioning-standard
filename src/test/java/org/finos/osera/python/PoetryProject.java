package org.finos.osera.python;

import org.finos.osera.providers.python.PythonVersioning;
import org.finos.osera.python.ConstraintStrategy.Requirements;
import org.finos.osera.python.PythonTools.Resolver;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class PoetryProject extends LockedProject {

    private static final Pattern REQUIREMENT = Pattern.compile("([A-Za-z0-9][A-Za-z0-9._-]*)(.*)");

    private final String requiresPython;

    PoetryProject(PythonVersioning versioning, IndexLayout layout, String requiresPython) {
        super(versioning, layout);
        this.requiresPython = requiresPython;
    }

    // Poetry has no constraint file: a constraint becomes a direct dependency, joined to a declaration of the same package.
    @Override
    void require(Requirements requirements) {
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
        write("pyproject.toml", """
          [project]
          name = "consumer"
          version = "1.0.0"
          requires-python = "%s"
          dependencies = [%s]

          [tool.poetry]
          package-mode = false

          %s""".formatted(requiresPython, quoted(dependencies), layout.poetrySources(versioning)));
    }

    @Override
    String lockFile() {
        return "poetry.lock";
    }

    @Override
    ProcessBuilder lockCommand(@Nullable Instant uploadedBefore) {
        ProcessBuilder builder = command("lock", "--no-cache");
        if (uploadedBefore != null) {
            // Poetry counts the age in whole days back from now.
            builder.environment().put("POETRY_SOLVER_MIN_RELEASE_AGE",
              Long.toString(Math.max(1, Duration.between(uploadedBefore, Instant.now()).toDays())));
        }
        return builder;
    }

    @Override
    ProcessBuilder upgradeCommand(String name) {
        return command("update", "--lock", "--no-cache", name);
    }

    /** Poetry drops a parent's requirement it cannot parse, with this warning. */
    @Override
    boolean droppedRequirement(String output, String name) {
        return Pattern.compile("Invalid requirement \\(" + Pattern.quote(MockPythonIndex.normalize(name)) + "(?![\\w-])").matcher(output).find();
    }

    @Override
    String install(String name) {
        return installIntoEnvironment(command("install", "--no-cache"), name);
    }

    @Override
    boolean lockCheck() {
        return passes(command("check", "--lock"), "changed significantly since poetry.lock was last generated");
    }

    private ProcessBuilder command(String... arguments) {
        List<String> command = new ArrayList<>(List.of(PythonTools.command(Resolver.POETRY), "--no-interaction", "--no-ansi"));
        command.addAll(List.of(arguments));
        ProcessBuilder builder = new ProcessBuilder(command);
        Map<String, String> env = builder.environment();
        env.keySet().removeIf(key -> key.startsWith("POETRY_") || key.equals("VIRTUAL_ENV"));
        env.put("POETRY_VIRTUALENVS_IN_PROJECT", "true");
        env.put("POETRY_CONFIG_DIR", subdirectory("poetry/config"));
        env.put("POETRY_CACHE_DIR", subdirectory("poetry/cache"));
        env.put("POETRY_DATA_DIR", subdirectory("poetry/data"));
        // Without it Poetry asks the system keyring for credentials to every source, which on macOS can prompt.
        env.put("PYTHON_KEYRING_BACKEND", "keyring.backends.null.Keyring");
        return builder;
    }
}
