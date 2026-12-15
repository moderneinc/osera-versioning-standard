package org.finos.osera.python;

import org.finos.osera.providers.python.PythonVersioning;
import org.finos.osera.python.PythonTools.Resolver;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.Arrays;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.finos.osera.python.IndexLayout.MERGED;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Whether a consumer gets the backpatch when it supports fewer Pythons than the release it patches. The
 * tools run on one Python, so the fixtures move around it: either it is one the backpatch leaves out, or
 * the one before it is.
 */
public record PythonCoverageTest(PythonVersioning versioning) {

    enum Shape {
        SAME_COVERAGE("the same coverage as the release"),
        SOURCE_PACKAGE("a wheel for some Pythons and a source package"),
        NARROWER_REQUIRES_PYTHON("a narrower Requires-Python"),
        MISSING_WHEEL("a wheel for some Pythons and no source package"),
        TWO_VERSIONS("two versions, each for some Pythons");

        private final String description;

        Shape(String description) {
            this.description = description;
        }

        /**
         * @param first the minor of the first Python the backpatch supports, or {@code osera.1} does
         * @return the version made for {@code python}
         */
        String publish(PythonVersioning versioning, String pkg, int first, int python) {
            String onlyNewer = ">=3." + first;
            // Python 3 wheels under a version-specific tag: each is usable on that one minor alone.
            String[] newerWheels = {"cp3%d-none-any".formatted(first), "cp3%d-none-any".formatted(first + 1)};
            return switch (this) {
                case SAME_COVERAGE -> versioning.publish(pkg, "1.4.1", 1, backpatch ->
                  backpatch.onPython(">=3.8").withSourcePackage());
                case SOURCE_PACKAGE -> versioning.publish(pkg, "1.4.1", 1, backpatch ->
                  backpatch.onPython(">=3.8").withWheels(newerWheels).withSourcePackage());
                case NARROWER_REQUIRES_PYTHON -> versioning.publish(pkg, "1.4.1", 1, backpatch ->
                  backpatch.onPython(onlyNewer).withSourcePackage());
                case MISSING_WHEEL -> versioning.publish(pkg, "1.4.1", 1, backpatch ->
                  backpatch.onPython(">=3.8").withWheels(newerWheels));
                case TWO_VERSIONS -> {
                    String newer = versioning.publish(pkg, "1.4.1", 1, backpatch ->
                      backpatch.onPython(onlyNewer).withSourcePackage());
                    String older = versioning.publish(pkg, "1.4.1", 2, backpatch ->
                      backpatch.onPython(">=3.8,<3." + first).withSourcePackage());
                    yield python < first ? older : newer;
                }
            };
        }

        @Override
        public String toString() {
            return description;
        }
    }

    static Stream<Arguments> cells() {
        return Arrays.stream(Shape.values()).flatMap(shape -> Arrays.stream(Resolver.values()).map(tool -> Arguments.of(shape, tool)));
    }

    @ParameterizedTest(name = "{displayName}, {0}, {1}")
    @MethodSource("cells")
    void onAPythonLeftOut(Shape shape, Resolver tool) {
        assertInstallsBackpatch(shape, tool, 1);
    }

    @ParameterizedTest(name = "{displayName}, {0}, {1}")
    @MethodSource("cells")
    void onAPythonCovered(Shape shape, Resolver tool) {
        assertInstallsBackpatch(shape, tool, 0);
    }

    private void assertInstallsBackpatch(Shape shape, Resolver tool, int ahead) {
        assumeTrue(PythonTools.isUsable(tool), tool + " is not installed");
        int python = PythonTools.pythonMinor();
        String pkg = versioning.freshPackage();
        versioning.mirror().publish(pkg, Release.of("1.4.0").onPython(">=3.8").withSourcePackage());
        versioning.mirror().publish(pkg, Release.of("1.4.1").onPython(">=3.8").withSourcePackage());
        String made = shape.publish(versioning, pkg, python + ahead, python);

        assertThat(install(tool, pkg, python + ahead - 1)).as("what %s installs for ~=1.4.1", tool).isEqualTo(made);
    }

    private String install(Resolver tool, String pkg, int oldest) {
        if (tool == Resolver.PIP) {
            return PythonProject.resolve(versioning, tool, MERGED, pkg, "~=1.4.1");
        }
        try (PythonProject project = PythonProject.locking(tool, versioning, MERGED, pkg + "~=1.4.1", ">=3." + oldest)) {
            return project.lockEvery(pkg).isEmpty() ? "nothing" : project.install(pkg);
        }
    }
}
