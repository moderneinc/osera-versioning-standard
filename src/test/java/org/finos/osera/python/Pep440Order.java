package org.finos.osera.python;

import java.util.Comparator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PEP 440 ordering for the subset the suites publish: an optional epoch, a numeric release, an optional {@code aN},
 * {@code bN} or {@code rcN}, an optional {@code .postN} and an optional local label. Anything else is refused.
 */
public enum Pep440Order implements Comparator<String> {
    INSTANCE;

    private static final Pattern VERSION = Pattern.compile("(?:(?<epoch>\\d+)!)?(?<release>\\d+(?:\\.\\d+)*)(?:(?<phase>a|b|rc)(?<pre>\\d+))?(?:\\.post(?<post>\\d+))?(?:\\+(?<local>[a-z0-9]+(?:[.\\-_][a-z0-9]+)*))?",
      Pattern.CASE_INSENSITIVE);

    @Override
    public int compare(String left, String right) {
        Matcher l = parse(left);
        Matcher r = parse(right);

        int epoch = Long.compare(epoch(l), epoch(r));
        if (epoch != 0) {
            return epoch;
        }
        int release = compareRelease(l.group("release"), r.group("release"));
        if (release != 0) {
            return release;
        }
        int pre = Long.compare(pre(l), pre(r));
        if (pre != 0) {
            return pre;
        }
        int post = Long.compare(post(l), post(r));
        if (post != 0) {
            return post;
        }
        return compareLocal(l.group("local"), r.group("local"));
    }

    private static Matcher parse(String version) {
        Matcher m = VERSION.matcher(version);
        if (!m.matches()) {
            throw new IllegalArgumentException("Not a version this TCK publishes: " + version);
        }
        return m;
    }

    private static long epoch(Matcher m) {
        return m.group("epoch") == null ? 0 : Long.parseLong(m.group("epoch"));
    }

    /** A release with no pre segment sorts above all of its prereleases. */
    private static long pre(Matcher m) {
        if (m.group("phase") == null) {
            return Long.MAX_VALUE;
        }
        long phase = switch (m.group("phase").toLowerCase()) {
            case "a" -> 0;
            case "b" -> 1;
            default -> 2;
        };
        return phase * 1_000_000_000L + Long.parseLong(m.group("pre"));
    }

    /** A release with no post segment sorts below its {@code .post0}. */
    private static long post(Matcher m) {
        return m.group("post") == null ? -1 : Long.parseLong(m.group("post"));
    }

    private static int compareRelease(String left, String right) {
        String[] l = left.split("\\.");
        String[] r = right.split("\\.");
        for (int i = 0; i < Math.max(l.length, r.length); i++) {
            long a = i < l.length ? Long.parseLong(l[i]) : 0;
            long b = i < r.length ? Long.parseLong(r[i]) : 0;
            if (a != b) {
                return Long.compare(a, b);
            }
        }
        return 0;
    }

    /**
     * Numeric segments compare as numbers and above alphanumeric ones, alphanumeric segments
     * compare case-insensitively as strings, and a label that runs out first sorts lower.
     */
    private static int compareLocal(String left, String right) {
        if (left == null || right == null) {
            return left == null ? (right == null ? 0 : -1) : 1;
        }
        String[] l = left.toLowerCase().split("[.\\-_]");
        String[] r = right.toLowerCase().split("[.\\-_]");
        for (int i = 0; i < Math.min(l.length, r.length); i++) {
            boolean lNumeric = l[i].matches("\\d+");
            boolean rNumeric = r[i].matches("\\d+");
            int comparison = lNumeric && rNumeric ? Long.compare(Long.parseLong(l[i]), Long.parseLong(r[i])) :
              lNumeric != rNumeric ? (lNumeric ? 1 : -1) : l[i].compareTo(r[i]);
            if (comparison != 0) {
                return comparison;
            }
        }
        return Integer.compare(l.length, r.length);
    }
}
