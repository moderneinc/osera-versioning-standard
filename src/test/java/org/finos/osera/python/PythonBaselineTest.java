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
import static org.junit.jupiter.api.Assertions.assertAll;

/** Releases that are not a plain {@code X.Y.Z}, patched the same way, the maintainer's next fix still ahead. */
public record PythonBaselineTest(PythonVersioning versioning) {

    enum Baseline {
        EPOCH("1!1.4.1", "1!1.4.0", "1!1.4.2", "~=1!1.4.1"),
        LOCAL_LABEL("1.4.1+cpu", "1.4.0+cpu", "1.4.2+cpu", "~=1.4.1"),
        POST_RELEASE("1.4.1.post1", "1.4.1", "1.4.1.post2", "~=1.4.1.post1");

        final String release;
        final String earlier;
        final String next;
        final String compatible;

        Baseline(String release, String earlier, String next, String compatible) {
            this.release = release;
            this.earlier = earlier;
            this.next = next;
            this.compatible = compatible;
        }

        @Override
        public String toString() {
            return release;
        }
    }

    static Stream<Arguments> cells() {
        return Arrays.stream(Baseline.values())
          .flatMap(baseline -> Arrays.stream(Resolver.values()).map(resolver -> Arguments.of(baseline, resolver)));
    }

    /** A consumer pinned to the vulnerable release exactly as it is spelled. */
    @ParameterizedTest(name = "{displayName}, {0}, {1}")
    @MethodSource("cells")
    void plainPin(Baseline baseline, Resolver resolver) {
        String pkg = versioning.freshPackage();
        String patched = publish(pkg, baseline);

        assertThat(PythonProject.resolve(versioning, resolver, MERGED, pkg, "==" + baseline.release))
          .as("what %s resolves for ==%s", resolver, baseline.release)
          .isEqualTo(patched);
    }

    /** A consumer free to take the maintainer's next fix: the backpatch until it ships, then the fix. */
    @ParameterizedTest(name = "{displayName}, {0}, {1}")
    @MethodSource("cells")
    void compatibleRelease(Baseline baseline, Resolver resolver) {
        String pkg = versioning.freshPackage();
        String patched = publish(pkg, baseline);
        String beforeTheFix = PythonProject.resolve(versioning, resolver, MERGED, pkg, baseline.compatible);
        versioning.publishUpstream(pkg, baseline.next);
        String afterTheFix = PythonProject.resolve(versioning, resolver, MERGED, pkg, baseline.compatible);

        assertAll(
          () -> assertThat(beforeTheFix).as("%s before %s ships", baseline.compatible, baseline.next).isEqualTo(patched),
          () -> assertThat(afterTheFix).as("%s once %s ships", baseline.compatible, baseline.next).isEqualTo(baseline.next));
    }

    private String publish(String pkg, Baseline baseline) {
        assertThat(versioning.spells(baseline.release)).as("%s has a spelling for a backpatch of %s", versioning, baseline.release).isTrue();
        versioning.publishUpstream(pkg, baseline.earlier, baseline.release);
        return versioning.publish(pkg, baseline.release);
    }
}
