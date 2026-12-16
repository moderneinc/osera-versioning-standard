package org.finos.osera.python;

import org.finos.osera.providers.python.PythonVersioning;

import java.util.List;

/** Which of the vulnerable releases a {@link Consumer} can be on the producer patches. */
enum PatchedReleases {
    NEWEST("only the newest release", "1.5.0"),
    LATEST_PER_PYTHON("the latest release for each Python", "1.4.1", "1.5.0"),
    EVERY_RELEASE_IN_USE("every release in use", "1.4.0", "1.4.1", "1.5.0");

    private final String description;
    private final List<String> releases;

    PatchedReleases(String description, String... releases) {
        this.description = description;
        this.releases = List.of(releases);
    }

    List<String> releases() {
        return releases;
    }

    /** Publishes each backpatch for the Pythons its release supports, with the same files. */
    void publish(PythonVersioning versioning, String pkg, int newest) {
        for (String release : releases) {
            versioning.publish(pkg, release, 1, backpatch ->
              backpatch.onPython(Consumer.requiresPython(release, newest)).withSourcePackage());
        }
    }

    @Override
    public String toString() {
        return description;
    }
}
