package org.finos.osera.python;

import org.finos.osera.providers.python.PythonVersioning;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.finos.osera.python.IndexLayout.MERGED;

/**
 * A consumer whose uv project was locked before the backpatch existed. The declaration
 * ({@code ~=1.4.1}) admits the backpatch, so only the lock file stands between them.
 */
public record PythonLockTest(PythonVersioning versioning) {

    @Test
    void relockPicksBackpatch() {
        String pkg = versioning.freshPackage();
        versioning.publishUpstream(pkg, "1.4.0", "1.4.1");
        try (PythonProject project = PythonProject.uv(versioning, MERGED, pkg + "~=1.4.1")) {
            assertThat(project.lock(pkg)).as("first lock").isEqualTo("1.4.1");
            String patched = versioning.publish(pkg, "1.4.1");

            assertThat(project.lock(pkg)).as("re-lock once the backpatch is published").isEqualTo(patched);
        }
    }

    @Test
    void upgradePackageMoves() {
        String pkg = versioning.freshPackage();
        versioning.publishUpstream(pkg, "1.4.0", "1.4.1");
        try (PythonProject project = PythonProject.uv(versioning, MERGED, pkg + "~=1.4.1")) {
            project.lock(pkg);
            String patched = versioning.publish(pkg, "1.4.1");

            assertThat(project.upgradePackage(pkg)).isEqualTo(patched);
        }
    }

    /** Whether CI's "is the lock file current" check would flag a project that has not taken the backpatch. */
    @Test
    void lockCheckNoticesBackpatch() {
        String pkg = versioning.freshPackage();
        versioning.publishUpstream(pkg, "1.4.0", "1.4.1");
        try (PythonProject project = PythonProject.uv(versioning, MERGED, pkg + "~=1.4.1")) {
            project.lock(pkg);
            versioning.publish(pkg, "1.4.1");

            assertThat(project.lockCheck()).as("uv lock --check flags the lock as stale").isFalse();
        }
    }

    /** The remediation chapter 2 recommends, written into a project that was already locked before the backpatch. */
    @ParameterizedTest(name = "{displayName}, {0}")
    @EnumSource(value = ConstraintStrategy.class, names = {"COMPATIBLE_OVERRIDE", "RANGE_OVERRIDE", "OVERRIDE"})
    void overrideOnLockedProject(ConstraintStrategy strategy) {
        String pkg = versioning.freshPackage();
        versioning.publishUpstream(pkg, "1.4.0", "1.4.1");
        try (PythonProject project = PythonProject.uv(versioning, MERGED, pkg + "~=1.4.1")) {
            project.lock(pkg);
            String patched = versioning.publish(pkg, "1.4.1");
            project.require(versioning, MERGED, strategy.apply(versioning, pkg + "~=1.4.1", pkg, "1.4.1"));

            assertThat(project.lock(pkg)).as("uv lock once %s is written", strategy).isEqualTo(patched);
        }
    }

    @Test
    void secondBackpatch() {
        String pkg = versioning.freshPackage();
        versioning.publishUpstream(pkg, "1.4.0", "1.4.1");
        String first = versioning.publish(pkg, "1.4.1", PythonVersioning.OSERA, 1);
        try (PythonProject project = PythonProject.uv(versioning, MERGED, pkg + "~=1.4.1")) {
            assertThat(project.lock(pkg)).as("first lock").isEqualTo(first);
            String second = versioning.publish(pkg, "1.4.1", PythonVersioning.OSERA, 2);

            assertThat(project.upgradePackage(pkg)).isEqualTo(second);
        }
    }
}
