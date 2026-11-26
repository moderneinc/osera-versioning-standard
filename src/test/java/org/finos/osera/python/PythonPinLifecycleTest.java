package org.finos.osera.python;

import org.finos.osera.providers.python.PythonVersioning;
import org.finos.osera.python.ConstraintStrategy.Requirements;
import org.finos.osera.python.PythonTools.Resolver;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.Arrays;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.finos.osera.python.ConstraintStrategy.COMPATIBLE_CONSTRAINTS;
import static org.finos.osera.python.ConstraintStrategy.COMPATIBLE_OVERRIDE;
import static org.finos.osera.python.ConstraintStrategy.CONSTRAINTS;
import static org.finos.osera.python.ConstraintStrategy.OVERRIDE;
import static org.finos.osera.python.ConstraintStrategy.RANGE_CONSTRAINTS;
import static org.finos.osera.python.ConstraintStrategy.RANGE_OVERRIDE;
import static org.finos.osera.python.IndexLayout.MERGED;

/** What a constraint written for our first backpatch freshly resolves to once the index holds more; green is the fix the consumer should have. */
public record PythonPinLifecycleTest(PythonVersioning versioning) {

    enum Later {
        NOTHING_MORE("nothing more"),
        SECOND_BACKPATCH("our second backpatch"),
        MAINTAINER_FIX("the maintainer's 1.4.2"),
        MAINTAINER_PRERELEASE("the maintainer's unreleased 1.4.2rc1"),
        RIVAL("a rival producer's backpatch");

        final String description;

        Later(String description) {
            this.description = description;
        }

        @Override
        public String toString() {
            return description;
        }
    }

    static Stream<Arguments> cells() {
        return Arrays.stream(Later.values()).flatMap(later ->
          Arrays.stream(Resolver.values()).flatMap(resolver ->
            Stream.of(CONSTRAINTS, RANGE_CONSTRAINTS, COMPATIBLE_CONSTRAINTS, OVERRIDE, RANGE_OVERRIDE, COMPATIBLE_OVERRIDE)
              .filter(strategy -> resolver == Resolver.UV || !strategy.isOverride())
              .map(strategy -> Arguments.of(later, resolver, strategy))));
    }

    @ParameterizedTest(name = "{displayName}, {0}, {1}, {2}")
    @MethodSource("cells")
    void takesNewestFix(Later later, Resolver resolver, ConstraintStrategy strategy) {
        String pkg = versioning.freshPackage();
        versioning.publishUpstream(pkg, "1.4.0", "1.4.1", "1.5.0", "2.0.0");
        String first = versioning.publish(pkg, "1.4.1", PythonVersioning.OSERA, 1);
        Requirements written = strategy.apply(versioning, pkg + "~=1.4.0", pkg, "1.4.1");

        String newest = switch (later) {
            case NOTHING_MORE -> first;
            case SECOND_BACKPATCH -> versioning.publish(pkg, "1.4.1", PythonVersioning.OSERA, 2);
            case MAINTAINER_FIX -> {
                versioning.publishUpstream(pkg, "1.4.2");
                yield "1.4.2";
            }
            case MAINTAINER_PRERELEASE -> {
                versioning.publishUpstream(pkg, "1.4.2rc1");
                yield first;
            }
            case RIVAL -> {
                versioning.publish(pkg, "1.4.1", "zenith", 1);
                yield first;
            }
        };

        assertThat(PythonProject.resolve(versioning, resolver, MERGED, pkg, written))
          .as("what %s resolves under %s written for %s, once the index also holds %s", resolver, strategy, first, later)
          .isEqualTo(newest);
    }
}
