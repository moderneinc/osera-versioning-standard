package org.finos.osera.python;

import org.finos.osera.providers.python.PythonVersioning;
import org.jspecify.annotations.Nullable;

/** How a consumer project is told to take a backpatch. */
public enum ConstraintStrategy {
    /** The declaration stays as it was; the project is only re-resolved. */
    UNCHANGED,
    /** The declaration becomes {@code ==<base>}. */
    BASE_PIN,
    /** The declaration becomes {@code ==<backpatch>}. */
    EXACT_PIN,
    /** The declaration becomes the scheme's compatible-release range, which also admits the maintainer's next patch. */
    COMPATIBLE_DECLARATION,
    /**
     * The declaration stays; a constraint ({@code -c} for pip and pip-compile, {@code constraint-dependencies}
     * for uv, a direct dependency for Poetry, which has no constraints) names the backpatch.
     */
    CONSTRAINTS,
    /** The declaration stays; uv's {@code override-dependencies} names the backpatch. */
    OVERRIDE,
    /** As {@link #CONSTRAINTS}, with the scheme's range of backpatches in place of one backpatch. */
    RANGE_CONSTRAINTS,
    /** As {@link #OVERRIDE}, with the scheme's range of backpatches in place of one backpatch. */
    RANGE_OVERRIDE,
    /** As {@link #CONSTRAINTS}, with a compatible-release range that also admits the maintainer's next patch. */
    COMPATIBLE_CONSTRAINTS,
    /** As {@link #OVERRIDE}, with a compatible-release range that also admits the maintainer's next patch. */
    COMPATIBLE_OVERRIDE;

    /** Whether this writes uv's {@code override-dependencies}, which no other resolver here has. */
    public boolean isOverride() {
        return this == OVERRIDE || this == RANGE_OVERRIDE || this == COMPATIBLE_OVERRIDE;
    }

    /**
     * @param declared what the consumer declared before, such as {@code acme-logger-1~=1.4.0}, or a
     *                 parent that brings {@code name} in
     * @param base     the release the backpatch patches; the exact forms name its newest backpatch
     */
    public Requirements apply(PythonVersioning versioning, String declared, String name, String base) {
        String pinned = name + "==" + versioning.newestBackpatch(name);
        String ranged = name + versioning.backpatchRange(base);
        String compatible = name + versioning.compatibleRange(base);
        return switch (this) {
            case UNCHANGED -> new Requirements(declared, null, null);
            case BASE_PIN -> new Requirements(name + "==" + base, null, null);
            case EXACT_PIN -> new Requirements(pinned, null, null);
            case COMPATIBLE_DECLARATION -> new Requirements(compatible, null, null);
            case CONSTRAINTS -> new Requirements(declared, pinned, null);
            case OVERRIDE -> new Requirements(declared, null, pinned);
            case RANGE_CONSTRAINTS -> new Requirements(declared, ranged, null);
            case RANGE_OVERRIDE -> new Requirements(declared, null, ranged);
            case COMPATIBLE_CONSTRAINTS -> new Requirements(declared, compatible, null);
            case COMPATIBLE_OVERRIDE -> new Requirements(declared, null, compatible);
        };
    }

    /** What a consumer project declares, in the form every resolver can be handed. */
    public record Requirements(String dependency, @Nullable String constraint, @Nullable String override) {

        public static Requirements of(String dependency) {
            return new Requirements(dependency, null, null);
        }
    }
}
