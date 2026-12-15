package org.finos.osera.providers.python;

import org.finos.osera.python.MockPythonIndex;
import org.finos.osera.python.Pep440Order;
import org.finos.osera.python.Release;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.UnaryOperator;

/**
 * How a producer spells a backpatch on a Python package index.
 *
 * <p>There is no constraint here, unlike {@code PackageVersioning}: how a consumer is told to take
 * a backpatch is a measured dimension of the Python suites, not a property of the scheme.
 */
public sealed abstract class PythonVersioning permits LocalLabel, PostReleaseLocalLabel {

    /** The producer every test speaks for unless it is asking what happens when there are several. */
    public static final String OSERA = "osera";

    private final MockPythonIndex mirror = new MockPythonIndex();
    private final MockPythonIndex patchIndex = new MockPythonIndex(mirror);
    private final AtomicInteger packages = new AtomicInteger();

    /**
     * A package name no other scenario is using. Both indexes serve the whole run and most
     * scenarios evolve what they hold, so a shared name leaks one scenario's future into another.
     */
    public final String freshPackage() {
        return "acme-logger-" + packages.incrementAndGet();
    }

    public final void publishUpstream(String name, String... releases) {
        for (String release : releases) {
            mirror.publish(name, release, List.of());
        }
    }

    public final String publish(String name, String base) {
        return publish(name, base, OSERA, 1);
    }

    /**
     * Publishes a backpatch of {@code base} to the patch index.
     *
     * @param patchSequence how many backpatches this producer has released against {@code base}
     * @return the version it was published at
     */
    public final String publish(String name, String base, String producer, int patchSequence) {
        if (!spells(base)) {
            throw new IllegalArgumentException(this + " has no spelling for a backpatch of " + base);
        }
        String patched = version(base, producer, patchSequence);
        patchIndex.publish(name, patched, List.of());
        return patched;
    }

    /** Publishes a backpatch covering the Pythons and files {@code coverage} gives it, rather than one wheel for every Python. */
    public final String publish(String name, String base, int patchSequence, UnaryOperator<Release> coverage) {
        String patched = version(base, OSERA, patchSequence);
        patchIndex.publish(name, coverage.apply(Release.of(patched)));
        return patched;
    }

    /** Publishes a backpatch the index dates to now, so a publish-age gate sees it as new. */
    public final String publishJustNow(String name, String base) {
        String patched = version(base, OSERA, 1);
        patchIndex.publish(name, patched, List.of(), Instant.now());
        return patched;
    }

    /**
     * The newest backpatch this producer has published. Which versions are theirs is a property of
     * the scheme, so the fixers ask rather than matching on the token themselves.
     */
    public final String newestBackpatch(String name) {
        return patchIndex.published(name).stream()
          .filter(this::isBackpatch)
          .max(Pep440Order.INSTANCE)
          .orElseThrow(() -> new IllegalStateException("No backpatch published for " + name));
    }

    /** Whether a version is one this producer published, as opposed to the maintainer's own. */
    public final boolean isBackpatch(String version) {
        return version.matches(".*" + backpatchPattern());
    }

    public boolean spells(String base) {
        return true;
    }

    /** A regular expression matching this producer's versions, for a tool that takes one. */
    public abstract String backpatchPattern();

    /** A specifier admitting every backpatch of a three-part {@code base} such as {@code 1.4.1}, from any producer, and no later release such as {@code 1.4.2}. */
    public abstract String backpatchRange(String base);

    /** A compatible-release specifier admitting every backpatch of a three-part {@code base} and the maintainer's later patches on its line. */
    public abstract String compatibleRange(String base);

    protected abstract String version(String base, String producer, int patchSequence);

    /** The proxy of public PyPI a consumer configures; it holds only the maintainer's releases. */
    public MockPythonIndex mirror() {
        return mirror;
    }

    public MockPythonIndex patchIndex() {
        return patchIndex;
    }
}
