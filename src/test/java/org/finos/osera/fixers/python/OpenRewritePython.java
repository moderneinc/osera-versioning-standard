package org.finos.osera.fixers.python;

import org.finos.osera.providers.python.PythonVersioning;
import org.finos.osera.python.ConstraintStrategy;
import org.openrewrite.Recipe;
import org.openrewrite.python.UpgradeDependencyVersion;
import org.openrewrite.python.UpgradeTransitiveDependencyVersion;

import java.util.EnumSet;
import java.util.Set;

import static org.finos.osera.python.ConstraintStrategy.BASE_PIN;
import static org.finos.osera.python.ConstraintStrategy.COMPATIBLE_DECLARATION;
import static org.finos.osera.python.ConstraintStrategy.CONSTRAINTS;
import static org.finos.osera.python.ConstraintStrategy.EXACT_PIN;

/** The stock upgrade recipes, once per strategy they can write. */
public final class OpenRewritePython implements PythonRemediator {

    @Override
    public Recipe asRecipe(PythonVersioning versioning, String name, String base, ConstraintStrategy strategy) {
        String backpatch = versioning.newestBackpatch(name);
        return switch (strategy) {
            case BASE_PIN -> new UpgradeDependencyVersion(name, "==" + base, null, null);
            case EXACT_PIN -> new UpgradeDependencyVersion(name, "==" + backpatch, null, null);
            case COMPATIBLE_DECLARATION -> new UpgradeDependencyVersion(name, versioning.compatibleRange(base), null, null);
            // Adds to an existing [tool.uv] constraint-dependencies array; it does not create one.
            case CONSTRAINTS -> new UpgradeTransitiveDependencyVersion(name, "==" + backpatch);
            default -> throw new IllegalArgumentException("No OpenRewrite recipe writes " + strategy);
        };
    }

    @Override
    public Set<ConstraintStrategy> strategies() {
        return EnumSet.of(BASE_PIN, EXACT_PIN, COMPATIBLE_DECLARATION, CONSTRAINTS);
    }

    @Override
    public String toString() {
        return "OpenRewrite";
    }
}
