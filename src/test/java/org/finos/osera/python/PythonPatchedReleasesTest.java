package org.finos.osera.python;

import org.finos.osera.providers.python.PythonVersioning;
import org.finos.osera.python.PythonTools.Resolver;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.finos.osera.python.IndexLayout.MERGED;

/** Which releases a producer has to patch for a consumer who only upgrades the package, changing no declaration. */
public record PythonPatchedReleasesTest(PythonVersioning versioning) {

    static Stream<Arguments> cells() {
        return Arrays.stream(PatchedReleases.values()).flatMap(patched ->
          Arrays.stream(Consumer.values()).flatMap(consumer ->
            Arrays.stream(Resolver.values()).map(tool -> Arguments.of(patched, consumer, tool))));
    }

    @ParameterizedTest(name = "{displayName}, {0}, {1}, {2}")
    @MethodSource("cells")
    void upgradeReachesBackpatch(PatchedReleases patched, Consumer consumer, Resolver tool) {
        PythonProject.assumeUsable(tool);
        int python = PythonTools.pythonMinor();

        // uv and Poetry lock both Pythons at once; the others answer only for the one they run on.
        List<String> versions = new ArrayList<>(upgrade(patched, consumer, tool, python));
        if (tool == Resolver.PIP || tool == Resolver.PIP_COMPILE) {
            versions.addAll(upgrade(patched, consumer, tool, python + 1));
        }

        assertThat(versions).as("what an upgrade moves the project to").isNotEmpty().allMatch(versioning::isBackpatch, "is a backpatch");
    }

    static Stream<Arguments> python27Cells() {
        return Stream.of(PatchedReleases.NEWEST, PatchedReleases.LATEST_PER_PYTHON).flatMap(patched ->
          Stream.of(">=1.4,<2", "==1.4.1", "~=1.4.1").map(requirement -> Arguments.of(patched, requirement)));
    }

    /** {@code 1.4.1} is the last release for Python 2.7, and {@code 1.5.0} supports Python 3 only. */
    @ParameterizedTest(name = "{displayName}, {0}, {1}")
    @MethodSource("python27Cells")
    void installOnPython27ReachesBackpatch(PatchedReleases patched, String requirement) {
        String pkg = versioning.freshPackage();
        for (String release : List.of("1.4.0", "1.4.1", "1.5.0")) {
            versioning.mirror().publish(pkg, onPython27Until15(Release.of(release), release));
        }
        for (String release : patched.releases()) {
            versioning.publish(pkg, release, 1, backpatch -> onPython27Until15(backpatch, release));
        }

        String installed = PipProject.installOnPython27(versioning, MERGED, pkg, requirement);

        assertThat(installed).matches(versioning::isBackpatch, "is a backpatch");
    }

    private static Release onPython27Until15(Release release, String base) {
        return base.equals("1.5.0") ? release.onPython(">=3.8") : release.onPython(">=2.7").withWheels("py2.py3-none-any");
    }

    private List<String> upgrade(PatchedReleases patched, Consumer consumer, Resolver tool, int firstPython) {
        String pkg = versioning.freshPackage();
        String declared = consumer.publishAndDeclare(versioning, pkg, firstPython);
        if (tool == Resolver.PIP) {
            patched.publish(versioning, pkg, firstPython);
            return List.of(PythonProject.resolve(versioning, tool, MERGED, pkg, ConstraintStrategy.Requirements.of(declared)));
        }
        try (LockedProject project = LockedProject.locking(tool, versioning, MERGED, declared, ">=3." + (firstPython - 1))) {
            assertThat(project.lock(pkg)).as("locked before any backpatch").isNotEmpty();
            patched.publish(versioning, pkg, firstPython);
            return project.upgradePackage(pkg);
        }
    }
}
