package org.finos.osera.python;

import org.finos.osera.providers.python.PythonVersioning;
import org.finos.osera.python.PythonTools.Resolver;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.Arrays;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** Whether each way of telling a consumer to take a backpatch gets it there, per resolver and index layout. */
public record PythonConstraintTest(PythonVersioning versioning) {

    /** What the consumer declared, and what the maintainer has shipped beyond the vulnerable {@code 1.4.1}. */
    enum Start {
        COMPATIBLE_RELEASE("~=1.4.0"),
        NEXT_MINOR_SHIPPED(">=1.4,<2", "1.5.0");

        final String declared;
        final String[] shippedLater;

        Start(String declared, String... shippedLater) {
            this.declared = declared;
            this.shippedLater = shippedLater;
        }

        @Override
        public String toString() {
            return declared + (shippedLater.length == 0 ? "" : " with " + String.join(", ", shippedLater) + " shipped");
        }
    }

    static Stream<Arguments> cells() {
        return Arrays.stream(Start.values()).flatMap(start ->
          Arrays.stream(Resolver.values()).flatMap(resolver ->
            Arrays.stream(IndexLayout.values()).flatMap(layout ->
              Arrays.stream(ConstraintStrategy.values())
                .filter(strategy -> resolver == Resolver.UV || !strategy.isOverride())
                .map(strategy -> Arguments.of(start, resolver, layout, strategy)))));
    }

    @ParameterizedTest(name = "{displayName}, {0}, {1}, {2}, {3}")
    @MethodSource("cells")
    void reachesBackpatch(Start start, Resolver resolver, IndexLayout layout, ConstraintStrategy strategy) {
        String pkg = versioning.freshPackage();
        versioning.publishUpstream(pkg, "1.4.0", "1.4.1");
        versioning.publishUpstream(pkg, start.shippedLater);
        versioning.publish(pkg, "1.4.1", PythonVersioning.OSERA, 1);
        String newest = versioning.publish(pkg, "1.4.1", PythonVersioning.OSERA, 2);

        assertThat(PythonProject.resolve(versioning, resolver, layout, pkg, strategy.apply(versioning, pkg + start.declared, pkg, "1.4.1")))
          .as("what %s resolves from %s under %s with %s", resolver, start.declared, layout, strategy)
          .isEqualTo(newest);
    }
}
