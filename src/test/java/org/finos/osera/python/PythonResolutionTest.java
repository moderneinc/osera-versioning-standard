package org.finos.osera.python;

import org.finos.osera.providers.python.PythonVersioning;
import org.finos.osera.python.PythonTools.Resolver;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.Arrays;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;

/** What a consumer resolves with no remediation tool involved, the maintainer having moved on to {@code 1.4.2}. */
public record PythonResolutionTest(PythonVersioning versioning) {

    static Stream<Arguments> resolversAndLayouts() {
        return Arrays.stream(Resolver.values())
          .flatMap(resolver -> Arrays.stream(IndexLayout.values()).map(layout -> Arguments.of(resolver, layout)));
    }

    /**
     * Without this, a "resolves the backpatch" cell could be an index that serves nothing else, and
     * a "nothing" cell could be a layout that reaches no index at all.
     */
    @ParameterizedTest(name = "{displayName}, {0}, {1}")
    @MethodSource("resolversAndLayouts")
    void control(Resolver resolver, IndexLayout layout) {
        String pkg = versioning.freshPackage();
        versioning.publishUpstream(pkg, "1.4.0", "1.4.1", "1.4.2");

        assertThat(PythonProject.resolve(versioning, resolver, layout, pkg, "==1.4.1")).isEqualTo("1.4.1");
    }

    @ParameterizedTest(name = "{displayName}, {0}, {1}")
    @MethodSource("resolversAndLayouts")
    void plainPin(Resolver resolver, IndexLayout layout) {
        String pkg = versioning.freshPackage();
        versioning.publishUpstream(pkg, "1.4.0", "1.4.1", "1.4.2");
        String patched = versioning.publish(pkg, "1.4.1");

        assertThat(PythonProject.resolve(versioning, resolver, layout, pkg, "==1.4.1"))
          .as("what %s resolves for ==1.4.1 under %s", resolver, layout)
          .isEqualTo(patched);
    }

    /** A consumer free to take the maintainer's next patch: the backpatch until it ships, then the patch. */
    @ParameterizedTest(name = "{displayName}, {0}, {1}")
    @MethodSource("resolversAndLayouts")
    void compatibleRelease(Resolver resolver, IndexLayout layout) {
        String pkg = versioning.freshPackage();
        versioning.publishUpstream(pkg, "1.4.0", "1.4.1");
        String patched = versioning.publish(pkg, "1.4.1");
        String beforeTheFix = PythonProject.resolve(versioning, resolver, layout, pkg, "~=1.4.1");
        versioning.publishUpstream(pkg, "1.4.2");
        String afterTheFix = PythonProject.resolve(versioning, resolver, layout, pkg, "~=1.4.1");

        assertAll(
          () -> assertThat(beforeTheFix).as("~=1.4.1 before 1.4.2 ships").isEqualTo(patched),
          () -> assertThat(afterTheFix).as("~=1.4.1 once 1.4.2 ships").isEqualTo("1.4.2"));
    }
}
