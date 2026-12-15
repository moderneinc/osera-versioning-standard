package org.finos.osera.python;

import org.finos.osera.fixers.python.EachPythonRemediator;
import org.finos.osera.fixers.python.PythonRemediator;
import org.finos.osera.providers.python.PythonVersioning;
import org.finos.osera.python.PythonTools.Resolver;
import org.junit.jupiter.api.Test;
import org.openrewrite.python.UpgradeDependencyVersion;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.finos.osera.python.IndexLayout.MERGED;
import static org.junit.jupiter.api.Assertions.assertAll;

/**
 * A uv project locked before the backpatch existed, and whether each remediation column leaves it
 * installing our newest backpatch. The starting {@code uv.lock} is what uv itself wrote.
 */
public record PythonTest(PythonVersioning versioning) {

    /**
     * Without this, a cell where the lock did not move means nothing: it could be a recipe that
     * cannot reach the mock index at all.
     */
    @Test
    void control() {
        String pkg = versioning.freshPackage();
        versioning.publishUpstream(pkg, "1.4.0", "1.4.1", "1.5.0");
        Map<String, String> before = lockedProject(pkg + ">=1.4,<1.5", pkg);

        Map<String, String> after = PythonBuild.remediate(new UpgradeDependencyVersion(pkg, "==1.5.0", null, null), before);

        assertThat(after.get("uv.lock")).as("OpenRewrite regenerated uv.lock").isNotEqualTo(before.get("uv.lock"));
        assertInstalls(after, pkg, "1.5.0");
    }

    @EachPythonRemediator
    void lockedDirect(PythonRemediator remediator, ConstraintStrategy strategy) {
        String pkg = versioning.freshPackage();
        versioning.publishUpstream(pkg, "1.4.0", "1.4.1");
        Map<String, String> before = lockedProject(pkg + ">=1.4,<2", pkg);
        String patched = versioning.publish(pkg, "1.4.1");

        assertInstalls(PythonBuild.remediate(PythonRemediator.recipe(remediator, versioning, pkg, "1.4.1", strategy), before),
          pkg, patched);
    }

    /** The declaration pins the vulnerable release, so a tool has to move the pin as well as the lock. */
    @EachPythonRemediator
    void pinnedDirect(PythonRemediator remediator, ConstraintStrategy strategy) {
        String pkg = versioning.freshPackage();
        versioning.publishUpstream(pkg, "1.4.0", "1.4.1", "1.5.0");
        Map<String, String> before = lockedProject(pkg + "==1.4.1", pkg);
        String patched = versioning.publish(pkg, "1.4.1");

        assertInstalls(PythonBuild.remediate(PythonRemediator.recipe(remediator, versioning, pkg, "1.4.1", strategy), before),
          pkg, patched);
    }

    @EachPythonRemediator
    void lockedTransitive(PythonRemediator remediator, ConstraintStrategy strategy) {
        String pkg = versioning.freshPackage();
        String wrapper = "acme-wrapper-" + pkg;
        versioning.publishUpstream(pkg, "1.4.0", "1.4.1");
        versioning.mirror().publish(wrapper, "2.0", List.of(pkg + ">=1.4,<2"));
        Map<String, String> before = lockedProject(wrapper + "==2.0", pkg);
        String patched = versioning.publish(pkg, "1.4.1");

        assertInstalls(PythonBuild.remediate(PythonRemediator.recipe(remediator, versioning, pkg, "1.4.1", strategy), before),
          pkg, patched);
    }

    /** uv locked one release for the Python {@code 1.5.0} dropped and another for the rest; both are vulnerable and both are patched. */
    @EachPythonRemediator
    void lockedPerPython(PythonRemediator remediator, ConstraintStrategy strategy) {
        String pkg = versioning.freshPackage();
        Map<String, String> before;
        try (PythonProject project = PythonProject.locking(Resolver.UV, versioning, MERGED,
          Consumer.RANGE.publishAndDeclare(versioning, pkg, 14), ">=3.13")) {
            assertThat(project.lockEvery(pkg)).as("the split lock").hasSize(2);
            before = Map.of("pyproject.toml", project.read("pyproject.toml"), "uv.lock", project.read("uv.lock"));
        }
        PatchedReleases.LATEST_PER_PYTHON.publish(versioning, pkg, 14);

        Map<String, String> after = PythonBuild.remediate(PythonRemediator.recipe(remediator, versioning, pkg, "1.4.1", strategy), before);

        try (PythonProject project = PythonProject.uv(after)) {
            assertAll(
              () -> assertThat(project.lockedVersions(pkg)).as("every version uv.lock holds")
                .hasSize(2).allMatch(versioning::isBackpatch, "is a backpatch"),
              () -> assertThat(project.lockCheck()).as("uv lock --check accepts the remediated project").isTrue());
        }
    }

    /** Locked on our first backpatch when the second ships. */
    @EachPythonRemediator
    void secondBackpatch(PythonRemediator remediator, ConstraintStrategy strategy) {
        String pkg = versioning.freshPackage();
        versioning.publishUpstream(pkg, "1.4.0", "1.4.1");
        versioning.publish(pkg, "1.4.1", PythonVersioning.OSERA, 1);
        Map<String, String> before = lockedProject(pkg + ">=1.4,<2", pkg);
        String newest = versioning.publish(pkg, "1.4.1", PythonVersioning.OSERA, 2);

        assertInstalls(PythonBuild.remediate(PythonRemediator.recipe(remediator, versioning, pkg, "1.4.1", strategy), before),
          pkg, newest);
    }

    private Map<String, String> lockedProject(String dependency, String pkg) {
        try (PythonProject project = PythonProject.locking(Resolver.UV, versioning, MERGED, dependency)) {
            project.lock(pkg);
            return Map.of("pyproject.toml", project.read("pyproject.toml"), "uv.lock", project.read("uv.lock"));
        }
    }

    /** What {@code uv sync --locked} would install: the lock's version, provided the lock still matches the project. */
    private static void assertInstalls(Map<String, String> remediated, String pkg, String expected) {
        try (PythonProject project = PythonProject.uv(remediated)) {
            assertAll(
              () -> assertThat(project.locked(pkg)).as("the version uv.lock holds").isEqualTo(expected),
              () -> assertThat(project.lockCheck()).as("uv lock --check accepts the remediated project").isTrue());
        }
    }
}
