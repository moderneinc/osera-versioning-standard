package org.finos.osera.fixers.python;

import org.finos.osera.providers.python.PythonVersioning;
import org.finos.osera.python.ConstraintStrategy;
import org.junit.jupiter.params.provider.Arguments;
import org.openrewrite.Recipe;

import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** A way a consumer's Python project might be moved onto a backpatch. */
public sealed interface PythonRemediator permits OpenRewritePython, RenovatePython {

    /**
     * @param name The dependency the scenario is about; the index holds every other one too.
     * @param base The release the backpatch patches.
     */
    Recipe asRecipe(PythonVersioning versioning, String name, String base, ConstraintStrategy strategy);

    /** The constraint strategies this column can be told to use. */
    Set<ConstraintStrategy> strategies();

    /** A toolchain nobody installed is a cell with no answer, which is not a refusal. */
    default boolean isInstalled() {
        return true;
    }

    static Recipe recipe(PythonRemediator remediator, PythonVersioning versioning, String name, String base,
                         ConstraintStrategy strategy) {
        assumeTrue(remediator.isInstalled(), remediator + " is not installed");
        return remediator.asRecipe(versioning, name, base, strategy);
    }

    /** Every column against every strategy it can express. */
    static Stream<Arguments> withStrategies() {
        return all().flatMap(remediator -> remediator.strategies().stream().sorted()
          .map(strategy -> Arguments.of(remediator, strategy)));
    }

    static Stream<PythonRemediator> all() {
        return Stream.of(
          new OpenRewritePython(),
          new RenovatePython.Stock(),
          new RenovatePython.Configured());
    }
}
