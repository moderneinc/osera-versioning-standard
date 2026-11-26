package org.finos.osera.python;

import org.finos.osera.providers.python.PythonVersioning;
import org.finos.osera.python.PythonTools.Resolver;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.finos.osera.python.ConstraintStrategy.COMPATIBLE_CONSTRAINTS;
import static org.finos.osera.python.ConstraintStrategy.COMPATIBLE_OVERRIDE;
import static org.finos.osera.python.ConstraintStrategy.CONSTRAINTS;
import static org.finos.osera.python.ConstraintStrategy.OVERRIDE;
import static org.finos.osera.python.ConstraintStrategy.RANGE_CONSTRAINTS;
import static org.finos.osera.python.ConstraintStrategy.RANGE_OVERRIDE;
import static org.finos.osera.python.ConstraintStrategy.UNCHANGED;
import static org.finos.osera.python.IndexLayout.MERGED;

/** The vulnerable package arrives through a parent the consumer does not control. */
public record PythonTransitiveTest(PythonVersioning versioning) {

    static Stream<Arguments> cells() {
        return Stream.of("==1.4.1", "~=1.4.1", "===1.4.1").flatMap(parentPin ->
          Arrays.stream(Resolver.values()).flatMap(resolver ->
            Stream.of(UNCHANGED, CONSTRAINTS, OVERRIDE, RANGE_CONSTRAINTS, RANGE_OVERRIDE, COMPATIBLE_CONSTRAINTS, COMPATIBLE_OVERRIDE)
              .filter(strategy -> resolver == Resolver.UV || !strategy.isOverride())
              .map(strategy -> Arguments.of(parentPin, resolver, strategy))));
    }

    @ParameterizedTest(name = "{displayName}, parent pins {0}, {1}, {2}")
    @MethodSource("cells")
    void reachesBackpatch(String parentPin, Resolver resolver, ConstraintStrategy strategy) {
        String pkg = versioning.freshPackage();
        String wrapper = "acme-wrapper-" + pkg;
        versioning.publishUpstream(pkg, "1.4.0", "1.4.1");
        versioning.mirror().publish(wrapper, "2.0", List.of(pkg + parentPin));
        String patched = versioning.publish(pkg, "1.4.1");

        assertThat(PythonProject.resolve(versioning, resolver, MERGED, pkg, strategy.apply(versioning, wrapper + "==2.0", pkg, "1.4.1")))
          .as("what %s resolves for %s when the parent pins %s, with %s", resolver, pkg, parentPin, strategy)
          .isEqualTo(patched);
    }
}
