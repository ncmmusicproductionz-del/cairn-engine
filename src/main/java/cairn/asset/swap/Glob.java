/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.asset.swap;

import java.util.regex.Pattern;

/** Sprite-name pattern with '*' (any run) and '?' (one char). Exact patterns skip regex entirely. */
public final class Glob {

    private final String pattern;
    private final Pattern regex; // null when the pattern has no wildcards

    private Glob(String pattern) {
        this.pattern = pattern;
        if (pattern.indexOf('*') < 0 && pattern.indexOf('?') < 0) {
            this.regex = null;
        } else {
            StringBuilder sb = new StringBuilder();
            for (char c : pattern.toCharArray()) {
                if (c == '*') sb.append(".*");
                else if (c == '?') sb.append('.');
                else sb.append(Pattern.quote(String.valueOf(c)));
            }
            this.regex = Pattern.compile(sb.toString());
        }
    }

    public static Glob of(String pattern) {
        if (pattern == null || pattern.isEmpty()) throw new IllegalArgumentException("empty sprite pattern");
        return new Glob(pattern);
    }

    public boolean isExact() { return regex == null; }

    public String pattern() { return pattern; }

    public boolean matches(String s) {
        if (s == null) return false;
        return regex == null ? pattern.equals(s) : regex.matcher(s).matches();
    }

    @Override public boolean equals(Object o) { return o instanceof Glob g && g.pattern.equals(pattern); }
    @Override public int hashCode() { return pattern.hashCode(); }
    @Override public String toString() { return pattern; }
}
