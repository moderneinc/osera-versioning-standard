package org.finos.osera.python;

import org.finos.osera.providers.python.PythonVersioning;
import org.finos.osera.python.PythonTools.Resolver;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.finos.osera.python.IndexLayout.MERGED;

/**
 * More than one producer patching the same release, the Python counterpart of
 * {@code NpmCrossProducerTest}. PEP 440 compares local segments part by part, strings lexically, so
 * the producer token decides before any sequence after it.
 */
public record PythonCrossProducerTest(PythonVersioning versioning) {

    private static final String RIVAL = "zenith";

    /** Told which backpatch it wants, does a consumer stay on ours when another sorts higher? */
    @ParameterizedTest(name = "{displayName}, {0}")
    @EnumSource(Resolver.class)
    void namedProducer(Resolver resolver) {
        String pkg = versioning.freshPackage();
        versioning.publishUpstream(pkg, "1.4.0", "1.4.1", "1.5.0", "2.0.0");
        String ours = versioning.publish(pkg, "1.4.1");
        versioning.publish(pkg, "1.4.1", RIVAL, 1);

        assertThat(PythonProject.resolve(versioning, resolver, MERGED, pkg, "==" + ours))
          .isEqualTo(ours);
    }

    /**
     * Five of ours against one of theirs, and nobody named a producer. Green means the count stayed
     * out of the comparison: under the local label the sequence sits after the producer token.
     */
    @ParameterizedTest(name = "{displayName}, {0}")
    @EnumSource(Resolver.class)
    void busierProducer(Resolver resolver) {
        String pkg = versioning.freshPackage();
        versioning.publishUpstream(pkg, "1.4.0", "1.4.1", "1.5.0", "2.0.0");
        for (int sequence = 1; sequence <= 5; sequence++) {
            versioning.publish(pkg, "1.4.1", PythonVersioning.OSERA, sequence);
        }
        String rival = versioning.publish(pkg, "1.4.1", RIVAL, 1);

        assertThat(PythonProject.resolve(versioning, resolver, MERGED, pkg, "~=1.4.1"))
          .as("five of ours against one of theirs")
          .isEqualTo(rival);
    }

    /** With nobody naming a producer, whose backpatch does a consumer actually install? */
    @ParameterizedTest(name = "{displayName}, {0}")
    @EnumSource(Resolver.class)
    void nobodyNamesAProducer(Resolver resolver) {
        String pkg = versioning.freshPackage();
        versioning.publishUpstream(pkg, "1.4.0", "1.4.1", "1.5.0", "2.0.0");
        String ours = versioning.publish(pkg, "1.4.1");
        versioning.publish(pkg, "1.4.1", RIVAL, 1);

        assertThat(PythonProject.resolve(versioning, resolver, MERGED, pkg, "~=1.4.1"))
          .isEqualTo(ours);
    }
}
