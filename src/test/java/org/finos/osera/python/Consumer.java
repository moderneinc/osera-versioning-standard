package org.finos.osera.python;

import org.finos.osera.providers.python.PythonVersioning;
import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * How a project comes to be on a vulnerable release, when the maintainer's {@code 1.4.0}, {@code 1.4.1} and
 * {@code 1.5.0} all are and {@code 1.5.0} dropped an older Python the project still supports.
 */
enum Consumer {
    RANGE("declares >=1.4,<2", "%1$s>=1.4,<2", null),
    LINE("declares ~=1.4.0", "%1$s~=1.4.0", null),
    PIN("declares ==1.4.1", "%1$s==1.4.1", null),
    OLDER_PIN("declares ==1.4.0", "%1$s==1.4.0", null),
    PIN_PER_PYTHON("declares ==1.4.1 or ==1.5.0, by Python", """
      %1$s==1.4.1; python_version < '3.%2$d'
      %1$s==1.5.0; python_version >= '3.%2$d'""", null),
    PARENT_RANGE("a parent requires >=1.4,<2", null, ">=1.4,<2"),
    PARENT_OLDER_PIN("a parent requires ==1.4.0", null, "==1.4.0"),
    PARENT_STRING_PIN("a parent requires ===1.4.1", null, "===1.4.1");

    private final String description;
    /** A format over the package and the minor of the first Python {@code 1.5.0} supports. */
    private final @Nullable String declares;
    private final @Nullable String parentRequires;

    Consumer(String description, @Nullable String declares, @Nullable String parentRequires) {
        this.description = description;
        this.declares = declares;
        this.parentRequires = parentRequires;
    }

    /**
     * Publishes the maintainer's releases of {@code pkg}, and the parent if there is one.
     *
     * @param firstPython the minor of the first Python {@code 1.5.0} supports
     * @return what the project declares, one requirement per line
     */
    String publishAndDeclare(PythonVersioning versioning, String pkg, int firstPython) {
        for (String release : List.of("1.4.0", "1.4.1", "1.5.0")) {
            versioning.mirror().publish(pkg, Release.of(release).onPython(requiresPython(release, firstPython)).withSourcePackage());
        }
        if (parentRequires != null) {
            String parent = "acme-wrapper-" + pkg;
            versioning.mirror().publish(parent, "2.0", List.of(pkg + parentRequires));
            return parent + "==2.0";
        }
        return declares.formatted(pkg, firstPython);
    }

    static String requiresPython(String release, int firstPython) {
        return release.equals("1.5.0") ? ">=3." + firstPython : ">=3.8";
    }

    @Override
    public String toString() {
        return description;
    }
}
