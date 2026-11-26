package org.finos.osera.providers.python;

import org.junit.platform.suite.api.SelectPackages;
import org.junit.platform.suite.api.Suite;

/**
 * A backpatch of {@code 1.4.1} is published as {@code 1.4.1.post1+osera}: a PEP 440 post-release
 * carrying the sequence, and a local label naming the producer.
 * <pre>
 * 1.4.1                the version being patched
 * 1.4.1.post1+osera    the first backpatch
 * 1.4.1.post2+osera    a second, for another CVE against the same release
 * 1.4.2                the maintainer's own patch, which supersedes both
 * </pre>
 * The post-release outranks any local label on {@code 1.4.1}, and {@code ==1.4.1} does not match it.
 */
@Suite
@SelectPackages("org.finos.osera.python")
public final class PostReleaseLocalLabel extends PythonVersioning {

    @Override
    protected String version(String base, String producer, int patchSequence) {
        return "%s.post%d+%s".formatted(base, patchSequence, producer);
    }

    @Override
    public String backpatchPattern() {
        return "\\.post\\d+\\+" + OSERA + "$";
    }

    /** Starts at {@code .post1}: PEP 440's {@code >1.4.1} excludes post-releases of {@code 1.4.1}. */
    @Override
    public String backpatchRange(String base) {
        int last = base.lastIndexOf('.');
        return ">=%s.post1,<%s.%d".formatted(base, base.substring(0, last), Integer.parseInt(base.substring(last + 1)) + 1);
    }

    /** {@code ~=1.4.1.post1} is {@code >=1.4.1.post1, ==1.4.*}, so it excludes {@code 1.4.1} itself. */
    @Override
    public String compatibleRange(String base) {
        return "~=" + base + ".post1";
    }

    @Override
    public String toString() {
        return "Post-release local label";
    }
}
