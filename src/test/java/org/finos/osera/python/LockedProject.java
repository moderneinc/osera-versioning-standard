package org.finos.osera.python;

import org.finos.osera.providers.python.PythonVersioning;
import org.finos.osera.python.ConstraintStrategy.Requirements;
import org.finos.osera.python.PythonTools.Resolver;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** A project whose tool writes a lock file, kept until closed so it can be locked more than once. */
abstract class LockedProject extends PythonProject {

    LockedProject(PythonVersioning versioning, IndexLayout layout) {
        super(versioning, layout);
    }

    static LockedProject of(Resolver tool, PythonVersioning versioning, IndexLayout layout, String requiresPython) {
        return switch (tool) {
            case UV -> new UvProject(versioning, layout, requiresPython);
            case PIP_COMPILE -> new PipCompileProject(versioning, layout);
            case POETRY -> new PoetryProject(versioning, layout, requiresPython);
            case PIP -> throw new IllegalArgumentException("pip writes no lock file");
        };
    }

    static LockedProject locking(Resolver tool, PythonVersioning versioning, IndexLayout layout, String dependency) {
        return locking(tool, versioning, layout, dependency, ANY_SUPPORTED_PYTHON);
    }

    /**
     * @param dependency     one requirement per line
     * @param requiresPython the Pythons the project supports, which uv and Poetry lock for all at once; pip-compile
     *                       resolves for the Python it runs on
     */
    static LockedProject locking(Resolver tool, PythonVersioning versioning, IndexLayout layout, String dependency, String requiresPython) {
        assumeUsable(tool);
        LockedProject locking = of(tool, versioning, layout, requiresPython);
        locking.require(Requirements.of(dependency));
        return locking;
    }

    abstract void require(Requirements requirements);

    abstract String lockFile();

    abstract ProcessBuilder lockCommand(@Nullable Instant uploadedBefore);

    abstract ProcessBuilder upgradeCommand(String name);

    /** @return the version of {@code name} the lock installs, or {@code "nothing"} if it holds none for the Python this runs on */
    abstract String install(String name);

    abstract boolean lockCheck();

    @Override
    List<String> resolve(String name, Requirements requirements, @Nullable Instant uploadedBefore) {
        require(requirements);
        return run(lockCommand(uploadedBefore), name);
    }

    /** @return every version the lock file then holds for {@code name}: none if the tool refused */
    List<String> lock(String name) {
        return run(lockCommand(null), name);
    }

    List<String> upgradePackage(String name) {
        return run(upgradeCommand(name), name);
    }

    List<String> lockedVersions(String name) {
        return lockEntry(Pattern.quote(MockPythonIndex.normalize(name))).matcher(read(lockFile()))
          .results().map(match -> match.group(1)).toList();
    }

    /** How the lock file writes a package, with its version as the first group. */
    Pattern lockEntry(String quotedName) {
        return Pattern.compile("(?m)^\\[\\[package]]\nname = \"" + quotedName + "\"\nversion = \"([^\"]+)\"");
    }

    /** Whether the tool said it dropped a parent's requirement on {@code name}, and so locked without it. */
    boolean droppedRequirement(String output, String name) {
        return false;
    }

    List<String> run(ProcessBuilder locking, String name) {
        String output = succeeded(locking, "Writing " + lockFile(), name);
        if (output == null) {
            return List.of();
        }
        List<String> locked = lockedVersions(name);
        if (locked.isEmpty() && !droppedRequirement(output, name)) {
            throw new IllegalStateException(lockFile() + " holds no " + name + ":\n" + output);
        }
        return locked;
    }

    String installIntoEnvironment(ProcessBuilder install, String name) {
        Outcome outcome = exec(install);
        if (outcome.output().contains("doesn't have a source distribution or wheel for the current platform")
            || outcome.output().contains("Unable to find installation candidates")) {
            return "nothing";
        }
        if (outcome.exitCode() != 0) {
            throw new IllegalStateException("Installing " + lockFile() + " failed:\n" + outcome.output());
        }
        Outcome installed = exec(new ProcessBuilder(directory.resolve(".venv/bin/python").toString(), "-I", "-c",
          "import importlib.metadata, sys; print(next((d.version for d in importlib.metadata.distributions(name=sys.argv[1])), 'nothing'))", name));
        if (installed.exitCode() != 0) {
            throw new IllegalStateException("Could not read what " + lockFile() + " installed:\n" + installed.output());
        }
        return installed.output().trim();
    }

    boolean passes(ProcessBuilder check, String... rejections) {
        Outcome outcome = exec(check);
        if (outcome.exitCode() != 0 && Stream.of(rejections).noneMatch(outcome.output()::contains)) {
            throw new IllegalStateException("Checking " + lockFile() + " failed:\n" + outcome.output());
        }
        return outcome.exitCode() == 0;
    }

    static String quoted(List<String> requirements) {
        return requirements.stream().map(requirement -> '"' + requirement + '"').collect(Collectors.joining(", "));
    }
}
