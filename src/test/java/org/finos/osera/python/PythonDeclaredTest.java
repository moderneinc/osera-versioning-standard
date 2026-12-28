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

/** What each common declaration resolves to against a realistic history, with the maintainer already on {@code 1.5.0} and {@code 2.0.0}. */
public record PythonDeclaredTest(PythonVersioning versioning) {

    static Stream<Arguments> cells() {
        return Stream.of("==1.4.1", "~=1.4.1", "==1.4.*", "~=1.4.0", ">=1.4.1,<1.5", ">1.4.0,<1.5", ">1.4.1,<1.5",
            "~=1.4", ">=1.4,<2", ">=1.4.1", "")
          .flatMap(declared -> Arrays.stream(Resolver.values()).map(resolver -> Arguments.of(declared, resolver)));
    }

    @ParameterizedTest(name = "{displayName}, \"{0}\", {1}")
    @MethodSource("cells")
    void reachesBackpatch(String declared, Resolver resolver) {
        String pkg = versioning.freshPackage();
        versioning.publishUpstream(pkg, "1.4.0", "1.4.1", "1.5.0", "2.0.0");
        String patched = versioning.publish(pkg, "1.4.1");

        assertThat(PythonProject.resolve(versioning, resolver, MERGED, pkg, declared))
          .as("what %s resolves for %s%s", resolver, pkg, declared)
          .isEqualTo(patched);
    }
}
