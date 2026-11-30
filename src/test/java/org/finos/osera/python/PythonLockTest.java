package org.finos.osera.python;

import org.finos.osera.providers.python.PythonVersioning;
import org.finos.osera.python.PythonTools.Resolver;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.Arrays;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.finos.osera.python.ConstraintStrategy.COMPATIBLE_CONSTRAINTS;
import static org.finos.osera.python.ConstraintStrategy.COMPATIBLE_OVERRIDE;
import static org.finos.osera.python.ConstraintStrategy.CONSTRAINTS;
import static org.finos.osera.python.ConstraintStrategy.OVERRIDE;
import static org.finos.osera.python.ConstraintStrategy.RANGE_CONSTRAINTS;
import static org.finos.osera.python.ConstraintStrategy.RANGE_OVERRIDE;
import static org.finos.osera.python.IndexLayout.MERGED;
import static org.junit.jupiter.api.Assertions.assertAll;

/**
 * A consumer whose project was locked before the backpatch existed. The declaration
 * ({@code ~=1.4.1}) admits the backpatch, so only the lock file stands between them.
 */
public record PythonLockTest(PythonVersioning versioning) {

    static Stream<Resolver> lockers() {
        return Arrays.stream(Resolver.values()).filter(Resolver::locks);
    }

    @ParameterizedTest(name = "{displayName}, {0}")
    @MethodSource("lockers")
    void relockPicksBackpatch(Resolver tool) {
        String pkg = versioning.freshPackage();
        versioning.publishUpstream(pkg, "1.4.0", "1.4.1");
        try (PythonProject project = PythonProject.locking(tool, versioning, MERGED, pkg + "~=1.4.1")) {
            assertThat(project.lock(pkg)).as("first lock").isEqualTo("1.4.1");
            String patched = versioning.publish(pkg, "1.4.1");

            assertThat(project.lock(pkg)).as("re-lock once the backpatch is published").isEqualTo(patched);
        }
    }

    @ParameterizedTest(name = "{displayName}, {0}")
    @MethodSource("lockers")
    void upgradePackageMoves(Resolver tool) {
        String pkg = versioning.freshPackage();
        versioning.publishUpstream(pkg, "1.4.0", "1.4.1");
        try (PythonProject project = PythonProject.locking(tool, versioning, MERGED, pkg + "~=1.4.1")) {
            project.lock(pkg);
            String patched = versioning.publish(pkg, "1.4.1");

            assertThat(project.upgradePackage(pkg)).isEqualTo(patched);
        }
    }

    /** Whether CI's "is the lock file current" check would flag a project that has not taken the backpatch. */
    @ParameterizedTest(name = "{displayName}, {0}")
    @MethodSource("lockers")
    void lockCheckNoticesBackpatch(Resolver tool) {
        String pkg = versioning.freshPackage();
        versioning.publishUpstream(pkg, "1.4.0", "1.4.1");
        try (PythonProject project = PythonProject.locking(tool, versioning, MERGED, pkg + "~=1.4.1")) {
            project.lock(pkg);
            versioning.publish(pkg, "1.4.1");

            assertThat(project.lockCheck()).as("the lock check flags the lock as stale").isFalse();
        }
    }

    static Stream<Arguments> writtenStrategies() {
        return lockers().flatMap(tool ->
          Stream.of(OVERRIDE, RANGE_OVERRIDE, COMPATIBLE_OVERRIDE, CONSTRAINTS, RANGE_CONSTRAINTS, COMPATIBLE_CONSTRAINTS)
            .filter(tool::accepts)
            .map(strategy -> Arguments.of(tool, strategy)));
    }

    /** Each way of writing the remediation, added to a project that was already locked before the backpatch. */
    @ParameterizedTest(name = "{displayName}, {0}, {1}")
    @MethodSource("writtenStrategies")
    void writtenOnLockedProject(Resolver tool, ConstraintStrategy strategy) {
        String pkg = versioning.freshPackage();
        versioning.publishUpstream(pkg, "1.4.0", "1.4.1");
        try (PythonProject project = PythonProject.locking(tool, versioning, MERGED, pkg + "~=1.4.1")) {
            project.lock(pkg);
            String patched = versioning.publish(pkg, "1.4.1");
            project.require(strategy.apply(versioning, pkg + "~=1.4.1", pkg, "1.4.1"));

            assertThat(project.lock(pkg)).as("%s locking again once %s is written", tool, strategy).isEqualTo(patched);
        }
    }

    @ParameterizedTest(name = "{displayName}, {0}")
    @MethodSource("lockers")
    void secondBackpatch(Resolver tool) {
        String pkg = versioning.freshPackage();
        versioning.publishUpstream(pkg, "1.4.0", "1.4.1");
        String first = versioning.publish(pkg, "1.4.1", PythonVersioning.OSERA, 1);
        try (PythonProject project = PythonProject.locking(tool, versioning, MERGED, pkg + "~=1.4.1")) {
            assertThat(project.lock(pkg)).as("first lock").isEqualTo(first);
            String second = versioning.publish(pkg, "1.4.1", PythonVersioning.OSERA, 2);

            assertThat(project.upgradePackage(pkg)).isEqualTo(second);
        }
    }

    /** Whether the pin keeps the local label, and pip accepts the hash written beside it. */
    @Test
    void hashesNameTheBackpatch() {
        String pkg = versioning.freshPackage();
        versioning.publishUpstream(pkg, "1.4.0", "1.4.1");
        String patched = versioning.publish(pkg, "1.4.1");
        try (PythonProject project = PythonProject.locking(Resolver.PIP_COMPILE, versioning, MERGED, pkg + "~=1.4.1")) {
            String pinned = project.lockWithHashes(pkg);
            String installed = project.installFromLock(pkg, true);

            assertAll(
              () -> assertThat(pinned).as("what requirements.txt pins").isEqualTo(patched),
              () -> assertThat(installed).as("what pip installs with --require-hashes").isEqualTo(patched));
        }
    }

    /** A hash-checked install from a lock written before the backpatch, without locking again. */
    @Test
    void hashedLockAfterBackpatch() {
        String pkg = versioning.freshPackage();
        versioning.publishUpstream(pkg, "1.4.0", "1.4.1");
        try (PythonProject project = PythonProject.locking(Resolver.PIP_COMPILE, versioning, MERGED, pkg + "~=1.4.1")) {
            project.lockWithHashes(pkg);
            String patched = versioning.publish(pkg, "1.4.1");

            assertThat(project.installFromLock(pkg, true)).as("what pip installs with --require-hashes").isEqualTo(patched);
        }
    }

    /** An install from a lock written before the backpatch, without locking again. */
    @Test
    void installFromStaleLock() {
        String pkg = versioning.freshPackage();
        versioning.publishUpstream(pkg, "1.4.0", "1.4.1");
        try (PythonProject project = PythonProject.locking(Resolver.PIP_COMPILE, versioning, MERGED, pkg + "~=1.4.1")) {
            project.lock(pkg);
            String patched = versioning.publish(pkg, "1.4.1");

            assertThat(project.installFromLock(pkg, false)).as("what pip installs from requirements.txt").isEqualTo(patched);
        }
    }
}
