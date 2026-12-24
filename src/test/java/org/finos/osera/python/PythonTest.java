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

    @EachPythonRemediator
    void lockedPerPython(PythonRemediator remediator, ConstraintStrategy strategy) {
        PythonProject.assumeUsable(Resolver.UV);
        int python = PythonTools.pythonMinor();
        String pkg = versioning.freshPackage();
        Map<String, String> before;
        try (LockedProject project = LockedProject.locking(Resolver.UV, versioning, MERGED,
          Consumer.RANGE.publishAndDeclare(versioning, pkg, python), ">=3." + (python - 1))) {
            assertThat(project.lock(pkg)).as("the split lock").hasSize(2);
            before = Map.of("pyproject.toml", project.read("pyproject.toml"), "uv.lock", project.read("uv.lock"));
        }
        PatchedReleases.LATEST_PER_PYTHON.publish(versioning, pkg, python);

        Map<String, String> after = PythonBuild.remediate(PythonRemediator.recipe(remediator, versioning, pkg, "1.4.1", strategy), before);

        try (UvProject project = UvProject.of(versioning, MERGED, after)) {
            assertAll(
              () -> assertThat(project.lockedVersions(pkg)).as("every version uv.lock holds")
                .hasSize(2).allMatch(versioning::isBackpatch, "is a backpatch"),
              () -> assertThat(project.lockCheck()).as("uv lock --check accepts the remediated project").isTrue());
        }
    }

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
        try (LockedProject project = LockedProject.locking(Resolver.UV, versioning, MERGED, dependency)) {
            project.lock(pkg);
            return Map.of("pyproject.toml", project.read("pyproject.toml"), "uv.lock", project.read("uv.lock"));
        }
    }

    private void assertInstalls(Map<String, String> remediated, String pkg, String expected) {
        try (UvProject project = UvProject.of(versioning, MERGED, remediated)) {
            assertAll(
              () -> assertThat(project.lockedVersions(pkg)).as("the version uv.lock holds").containsExactly(expected),
              () -> assertThat(project.lockCheck()).as("uv lock --check accepts the remediated project").isTrue());
        }
    }
}
