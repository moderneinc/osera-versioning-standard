package org.finos.osera.python;

import org.finos.osera.providers.python.PythonVersioning;
import org.finos.osera.python.PythonTools.Resolver;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.finos.osera.python.IndexLayout.MERGED;

/**
 * How old a version has to be before a resolver will take it, with uv's {@code --exclude-newer},
 * the {@code --uploaded-prior-to} of pip and pip-compile, and Poetry's {@code solver.min-release-age}
 * set one day back.
 */
public record PythonPublishAgeTest(PythonVersioning versioning) {

    private static final String UPSTREAM_FIX = "1.4.2";

    @ParameterizedTest(name = "{displayName}, {0}")
    @EnumSource(Resolver.class)
    void freshBackpatch(Resolver resolver) {
        String pkg = versioning.freshPackage();
        versioning.publishUpstream(pkg, "1.4.0", "1.4.1", "1.5.0", "2.0.0");
        String patched = versioning.publish(pkg, "1.4.1", 1, backpatch -> backpatch.uploaded(Instant.now()));

        assertThat(PythonProject.resolveUploadedBefore(versioning, resolver, MERGED, pkg, "==" + patched, aDayAgo()))
          .as("what %s resolves for a backpatch published minutes ago", resolver)
          .isEqualTo(patched);
    }

    /**
     * The same question for the maintainer's own fix. Something older satisfies the requirement here,
     * so a resolver that declines the new version falls back to it.
     */
    @ParameterizedTest(name = "{displayName}, {0}")
    @EnumSource(Resolver.class)
    void freshMaintainerFix(Resolver resolver) {
        String pkg = versioning.freshPackage();
        versioning.publishUpstream(pkg, "1.4.0", "1.4.1", "1.5.0", "2.0.0");
        versioning.mirror().publish(pkg, Release.of(UPSTREAM_FIX).uploaded(Instant.now()));

        assertThat(PythonProject.resolveUploadedBefore(versioning, resolver, MERGED, pkg, "~=1.4.1", aDayAgo()))
          .as("what %s resolves for ~=1.4.1 when the maintainer's fix is minutes old", resolver)
          .isEqualTo(UPSTREAM_FIX);
    }

    private static Instant aDayAgo() {
        return Instant.now().minus(Duration.ofDays(1));
    }
}
