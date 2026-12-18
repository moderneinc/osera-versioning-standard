package org.finos.osera.python;

import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.List;

/**
 * One version of a package as an index holds it: what it requires, which Pythons it supports and which
 * files it ships. By default a single {@code py3-none-any} wheel that names no {@code Requires-Python}.
 */
public record Release(String version, List<String> requiresDist, @Nullable String requiresPython,
                      List<String> wheelTags, boolean sourcePackage, Instant uploadedAt) {

    /** Long enough ago that no publish-age gate holds it back. */
    static final Instant LONG_AGO = Instant.parse("2020-01-01T00:00:00Z");

    public static Release of(String version) {
        return new Release(version, List.of(), null, List.of("py3-none-any"), false, LONG_AGO);
    }

    public Release requiring(List<String> requiresDist) {
        return new Release(version, List.copyOf(requiresDist), requiresPython, wheelTags, sourcePackage, uploadedAt);
    }

    public Release onPython(String requiresPython) {
        return new Release(version, requiresDist, requiresPython, wheelTags, sourcePackage, uploadedAt);
    }

    public Release withWheels(String... wheelTags) {
        return new Release(version, requiresDist, requiresPython, List.of(wheelTags), sourcePackage, uploadedAt);
    }

    public Release withSourcePackage() {
        return new Release(version, requiresDist, requiresPython, wheelTags, true, uploadedAt);
    }

    public Release uploaded(Instant uploadedAt) {
        return new Release(version, requiresDist, requiresPython, wheelTags, sourcePackage, uploadedAt);
    }

    /** The core metadata both a wheel and a source package carry. */
    String metadata(String name) {
        StringBuilder metadata = new StringBuilder("Metadata-Version: 2.2\nName: %s\nVersion: %s\n".formatted(name, version));
        if (requiresPython != null) {
            metadata.append("Requires-Python: ").append(requiresPython).append('\n');
        }
        requiresDist.forEach(requirement -> metadata.append("Requires-Dist: ").append(requirement).append('\n'));
        return metadata.append('\n').toString();
    }
}
