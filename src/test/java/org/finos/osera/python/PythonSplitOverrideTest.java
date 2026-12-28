package org.finos.osera.python;

import org.finos.osera.providers.python.PythonVersioning;
import org.finos.osera.python.ConstraintStrategy.Requirements;
import org.finos.osera.python.PythonTools.Resolver;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.finos.osera.python.IndexLayout.MERGED;

/**
 * What a uv override does to a lock that holds {@code 1.4.1} for an older Python and {@code 1.5.0} for the
 * rest, each with a backpatch.
 */
public record PythonSplitOverrideTest(PythonVersioning versioning) {

    enum Parent {
        RANGE("a parent requires >=1.4,<2", "%1$s>=1.4,<2"),
        STRING_PIN("a parent requires ===1.4.1 or ===1.5.0, by Python",
          "%1$s===1.4.1 ; python_version < '3.%2$d'", "%1$s===1.5.0 ; python_version >= '3.%2$d'");

        private final String description;
        private final List<String> requires;

        Parent(String description, String... requires) {
            this.description = description;
            this.requires = List.of(requires);
        }

        @Override
        public String toString() {
            return description;
        }
    }

    enum OverrideScope {
        OLDEST("the oldest line", "%1$s%3$s"),
        NEWEST("the newest line", "%1$s%4$s"),
        NEWEST_ON_ITS_PYTHONS("the newest line, on its Pythons only", "%1$s%4$s ; python_version >= '3.%2$d'"),
        EVERY_LINE("every line, each on its Pythons", """
          %1$s%3$s ; python_version < '3.%2$d'
          %1$s%4$s ; python_version >= '3.%2$d'""");

        private final String description;
        private final String requirements;

        OverrideScope(String description, String requirements) {
            this.description = description;
            this.requirements = requirements;
        }

        String of(PythonVersioning versioning, String pkg, int firstPython) {
            return requirements.formatted(pkg, firstPython, versioning.compatibleRange("1.4.1"), versioning.compatibleRange("1.5.0"));
        }

        @Override
        public String toString() {
            return description;
        }
    }

    static Stream<Arguments> cells() {
        return Arrays.stream(Parent.values()).flatMap(parent ->
          Arrays.stream(OverrideScope.values()).map(scope -> Arguments.of(parent, scope)));
    }

    @ParameterizedTest(name = "{displayName}, {0}, override {1}")
    @MethodSource("cells")
    void everyPythonInstallsItsOwnBackpatch(Parent parent, OverrideScope scope) {
        PythonProject.assumeUsable(Resolver.UV);
        int python = PythonTools.pythonMinor();

        List<String> installed = List.of(
          installed(parent, scope, python + 1),
          installed(parent, scope, python));

        assertThat(installed).as("installed on the older Python, and on the newer").satisfiesExactly(
          older -> assertThat(older).startsWith("1.4.1").matches(versioning::isBackpatch, "is a backpatch"),
          newer -> assertThat(newer).startsWith("1.5.0").matches(versioning::isBackpatch, "is a backpatch"));
    }

    /** @param firstPython the minor of the first Python {@code 1.5.0} supports, which the one running may be older than */
    private String installed(Parent parent, OverrideScope scope, int firstPython) {
        String pkg = versioning.freshPackage();
        Consumer.RANGE.publishAndDeclare(versioning, pkg, firstPython);
        String wrapper = "acme-wrapper-" + pkg;
        versioning.mirror().publish(wrapper, "2.0", parent.requires.stream().map(requirement -> requirement.formatted(pkg, firstPython)).toList());
        String declared = wrapper + "==2.0";
        try (LockedProject project = LockedProject.locking(Resolver.UV, versioning, MERGED, declared, ">=3." + (firstPython - 1))) {
            assertThat(project.lock(pkg)).as("the split lock").containsExactlyInAnyOrder("1.4.1", "1.5.0");
            PatchedReleases.LATEST_PER_PYTHON.publish(versioning, pkg, firstPython);
            project.require(new Requirements(declared, null, scope.of(versioning, pkg, firstPython)));
            return project.lock(pkg).isEmpty() ? "uv lock failed" : project.install(pkg);
        }
    }
}
