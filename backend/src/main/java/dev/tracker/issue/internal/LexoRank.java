package dev.tracker.issue.internal;

import org.jspecify.annotations.Nullable;

/**
 * Rank arithmetic (D9): ranks are strings over [0-9a-z], ordered byte by byte. A new rank strictly
 * between any two existing ones always exists, so moving an item rewrites only that item. Ranks grow
 * longer as one gap is split again and again; {@link RankRebalancer} then respaces them all.
 *
 * <p>This is the midpoint algorithm of "fractional indexing" over base 36, as used by Jira's
 * LexoRank. Generated ranks never end in '0', which keeps a midpoint available between any two.
 */
final class LexoRank {

    static final String DIGITS = "0123456789abcdefghijklmnopqrstuvwxyz";
    static final int BASE = DIGITS.length();
    /** Width of evenly spaced ranks after rebalancing. */
    static final int WIDTH = 6;
    /** Longer ranks than this trigger a rebalance. */
    static final int MAX_LENGTH = 12;

    private LexoRank() {}

    /**
     * A rank strictly between {@code before} and {@code after}; null means "no neighbour on that side".
     *
     * @throws IllegalArgumentException unless before < after
     */
    static String between(@Nullable String before, @Nullable String after) {
        String a = before == null ? "" : before;
        if (after != null && a.compareTo(after) >= 0) {
            throw new IllegalArgumentException("Rank '" + a + "' is not before '" + after + "'");
        }
        return midpoint(a, after);
    }

    /**
     * A rank after {@code last} for appending (new issues): steps the first {@link #WIDTH} digits by a
     * fixed amount rather than halving the open-ended gap, so appending keeps ranks short.
     */
    static String after(@Nullable String last) {
        if (last == null) {
            return spaced(0, 1);
        }
        long value = 0;
        for (int d = 0; d < WIDTH; d++) {
            value = value * BASE + DIGITS.indexOf(digitAt(last, d));
        }
        long next = value + APPEND_STEP;
        if (next >= (long) Math.pow(BASE, WIDTH)) {
            return between(last, null); // the top is full: fall back until the next rebalance
        }
        // The result is WIDTH digits greater than last's first WIDTH digits, hence greater than last.
        return format(next, WIDTH);
    }

    /** Gap left between appended ranks: 36² ≈ 1,300 — room for ~800,000 appends above a rebalanced range. */
    static final long APPEND_STEP = (long) BASE * BASE;

    private static String midpoint(String a, @Nullable String b) {
        if (b != null) {
            // Shared prefix: the midpoint shares it too.
            int n = 0;
            while (n < b.length() && digitAt(a, n) == b.charAt(n)) {
                n++;
            }
            if (n > 0) {
                return b.substring(0, n) + midpoint(a.length() > n ? a.substring(n) : "", b.substring(n));
            }
        }
        int digitA = a.isEmpty() ? 0 : DIGITS.indexOf(a.charAt(0));
        int digitB = b == null ? BASE : DIGITS.indexOf(b.charAt(0));
        if (digitB - digitA > 1) {
            return String.valueOf(DIGITS.charAt((digitA + digitB) / 2));
        }
        // Adjacent first digits: b's first digit alone is already between, if b goes on after it.
        if (b != null && b.length() > 1) {
            return b.substring(0, 1);
        }
        return DIGITS.charAt(digitA) + midpoint(a.length() > 1 ? a.substring(1) : "", null);
    }

    private static char digitAt(String s, int i) {
        return i < s.length() ? s.charAt(i) : '0';
    }

    /**
     * The i-th (0-based) of {@code count} evenly spaced ranks of {@link #WIDTH} digits (wider if
     * needed). They fill the middle half of the range, leaving room above for appending and below
     * for moves to the top.
     */
    static String spaced(long i, long count) {
        int width = WIDTH;
        while (Math.pow(BASE, width) / 2 / (count + 1) < 2) {
            width++;
        }
        double range = Math.pow(BASE, width);
        long value = (long) Math.floor(range / 4 + (i + 1) * (range / 2 / (count + 1)));
        return format(value, width);
    }

    /** {@code value} as {@code width} base-36 digits, never ending in '0' (see the class comment). */
    private static String format(long value, int width) {
        long v = value % BASE == 0 ? value + 1 : value; // callers leave gaps of ≥ 2, so order is kept
        StringBuilder digits = new StringBuilder();
        for (int d = 0; d < width; d++) {
            digits.append(DIGITS.charAt((int) (v % BASE)));
            v /= BASE;
        }
        return digits.reverse().toString();
    }
}
