package io.casehub.desiredstate.plugin.runtime;

import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class VersionRangeChecker {

    private static final Pattern RANGE_PATTERN = Pattern.compile(
        "([\\[\\(])\\s*([^,\\]\\)]*)\\s*,\\s*([^\\]\\)]*)\\s*([\\]\\)])");
    private static final Pattern EXACT_PATTERN = Pattern.compile(
        "\\[\\s*([^,\\]]+)\\s*\\]");

    public static boolean contains(String rangeSpec, String version) {
        return parse(rangeSpec).contains(parseVersion(version));
    }

    public static VersionRange parse(String rangeSpec) {
        Objects.requireNonNull(rangeSpec, "rangeSpec");
        if (rangeSpec.isBlank()) {
            throw new IllegalArgumentException("Version range must not be empty");
        }
        String trimmed = rangeSpec.trim();

        Matcher exact = EXACT_PATTERN.matcher(trimmed);
        if (exact.matches() && !trimmed.contains(",")) {
            var v = parseVersion(exact.group(1).trim());
            return new VersionRange(v, true, v, true);
        }

        Matcher range = RANGE_PATTERN.matcher(trimmed);
        if (!range.matches()) {
            throw new IllegalArgumentException(
                "Invalid version range: '%s'. Expected Maven range syntax, e.g. [1.0,2.0)".formatted(rangeSpec));
        }

        boolean lowerInclusive = range.group(1).equals("[");
        String lowerStr = range.group(2).trim();
        String upperStr = range.group(3).trim();
        boolean upperInclusive = range.group(4).equals("]");

        ComparableVersion lower = lowerStr.isEmpty() ? null : parseVersion(lowerStr);
        ComparableVersion upper = upperStr.isEmpty() ? null : parseVersion(upperStr);

        return new VersionRange(lower, lowerInclusive, upper, upperInclusive);
    }

    static ComparableVersion parseVersion(String version) {
        return new ComparableVersion(version);
    }

    public record VersionRange(
        ComparableVersion lower, boolean lowerInclusive,
        ComparableVersion upper, boolean upperInclusive
    ) {
        public boolean contains(ComparableVersion version) {
            if (lower != null) {
                int cmp = version.compareTo(lower);
                if (lowerInclusive ? cmp < 0 : cmp <= 0) return false;
            }
            if (upper != null) {
                int cmp = version.compareTo(upper);
                if (upperInclusive ? cmp > 0 : cmp >= 0) return false;
            }
            return true;
        }
    }

    public record ComparableVersion(String value) implements Comparable<ComparableVersion> {
        public ComparableVersion {
            Objects.requireNonNull(value, "version");
        }

        @Override
        public int compareTo(ComparableVersion other) {
            String[] a   = numericPart(this.value).split("\\.");
            String[] b   = numericPart(other.value).split("\\.");
            int      len = Math.max(a.length, b.length);
            for (int i = 0; i < len; i++) {
                int ai = i < a.length ? Integer.parseInt(a[i]) : 0;
                int bi = i < b.length ? Integer.parseInt(b[i]) : 0;
                if (ai != bi) {return Integer.compare(ai, bi);}
            }
            return 0;
        }

        private static String numericPart(String version) {
            int dash = version.indexOf('-');
            return dash >= 0 ? version.substring(0, dash) : version;
        }

    }

    private VersionRangeChecker() {}
}
