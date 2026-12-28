package org.finos.osera.python;

import org.finos.osera.providers.python.PythonVersioning;
import org.finos.osera.python.ConstraintStrategy.Requirements;
import org.finos.osera.python.PythonTools.Resolver;
import org.jspecify.annotations.Nullable;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assumptions.abort;

final class PipCompileProject extends LockedProject {

    PipCompileProject(PythonVersioning versioning, IndexLayout layout) {
        super(versioning, layout);
    }

    static PipCompileProject locking(PythonVersioning versioning, IndexLayout layout, String dependency) {
        assumeUsable(Resolver.PIP_COMPILE);
        PipCompileProject locking = new PipCompileProject(versioning, layout);
        locking.require(Requirements.of(dependency));
        return locking;
    }

    @Override
    void require(Requirements requirements) {
        String in = requirements.dependency() + "\n";
        if (requirements.constraint() != null) {
            write("constraints.txt", requirements.constraint() + "\n");
            in += "-c constraints.txt\n";
        }
        write("requirements.in", in);
    }

    @Override
    String lockFile() {
        return "requirements.txt";
    }

    /** pip-compile pins with {@code ===} where a parent asked for {@code ===}. */
    @Override
    Pattern lockEntry(String quotedName) {
        return Pattern.compile("(?mi)^" + quotedName + "===?([^\\s\\\\;]+)");
    }

    @Override
    ProcessBuilder lockCommand(@Nullable Instant uploadedBefore) {
        return uploadedBefore == null ? command() : command("--uploaded-prior-to", uploadedBefore.toString());
    }

    @Override
    ProcessBuilder upgradeCommand(String name) {
        return command("--upgrade-package", name);
    }

    List<String> lockWithHashes(String name) {
        return run(command("--generate-hashes"), name);
    }

    @Override
    String install(String name) {
        return installWith(name, "-r", "requirements.txt");
    }

    String installRequiringHashes(String name) {
        return installWith(name, "--require-hashes", "-r", "requirements.txt");
    }

    private String installWith(String name, String... arguments) {
        String installed = PipProject.dryRun(this, name, List.of(arguments));
        return installed == null ? "nothing" : installed;
    }

    @Override
    boolean lockCheck() {
        return abort("pip-compile has no check mode");
    }

    private ProcessBuilder command(String... arguments) {
        Path cache = unchecked(() -> Files.createTempDirectory(directory, "cache"));
        List<String> command = new ArrayList<>(List.of(PythonTools.command(Resolver.PIP_COMPILE),
          "--quiet", "--no-header", "--strip-extras", "--no-emit-index-url", "--no-emit-trusted-host",
          "--cache-dir", cache.toString(), "--trusted-host", "127.0.0.1", "--pip-args", "--no-cache-dir"));
        command.addAll(layout.pipArguments(versioning));
        command.addAll(List.of(arguments));
        command.addAll(List.of("requirements.in", "--output-file", "requirements.txt"));
        return PipProject.environment(new ProcessBuilder(command));
    }
}
