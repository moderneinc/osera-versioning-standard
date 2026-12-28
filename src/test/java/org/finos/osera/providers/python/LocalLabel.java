package org.finos.osera.providers.python;

import org.junit.platform.suite.api.SelectPackages;
import org.junit.platform.suite.api.Suite;

/**
 * A backpatch of {@code 1.4.1} is published as {@code 1.4.1+osera.1}, a PEP 440 local label on the
 * release being patched.
 * <pre>
 * 1.4.1            the version being patched
 * 1.4.1+osera.1    the first backpatch
 * 1.4.1+osera.2    a second, for another CVE against the same release
 * 1.4.2            the maintainer's own patch, which supersedes both
 * </pre>
 * No zero-padding: PEP 440 compares numeric local segments as numbers. A release that already
 * carries a local label, such as {@code 1.4.1+cpu}, keeps it and gains ours after it: {@code 1.4.1+cpu.osera.1}.
 */
@Suite
@SelectPackages("org.finos.osera.python")
public final class LocalLabel extends PythonVersioning {

    @Override
    protected String version(String base, String producer, int patchSequence) {
        return "%s%s%s.%d".formatted(base, base.contains("+") ? "." : "+", producer, patchSequence);
    }

    @Override
    public String backpatchPattern() {
        return "[+.]" + OSERA + "\\.\\d+$";
    }

    /** {@code ==1.4.1} matches every local label on {@code 1.4.1}, and {@code 1.4.1} itself. */
    @Override
    public String backpatchRange(String base) {
        return "==" + base;
    }

    @Override
    public String compatibleRange(String base) {
        return "~=" + base;
    }

    @Override
    public String toString() {
        return "Local label";
    }
}
