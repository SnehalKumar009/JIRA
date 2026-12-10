package dev.tracker.issue.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

class LexoRankTests {

    @Test
    void betweenIsStrictlyBetween() {
        assertThat(LexoRank.between("a", "c")).isEqualTo("b");
        assertThat(LexoRank.between(null, null)).isEqualTo("i");
        assertBetween(null, "000001");
        assertBetween("zzzzzz", null);
        assertBetween("a00000", "a00001");
        assertBetween("a", "a1");
        assertBetween("az", "b");
        assertBetween("0000000001", "0000001000");
    }

    @Test
    void generatedRanksNeverEndInZero() {
        Random random = new Random(42);
        List<String> ranks = new ArrayList<>(List.of(LexoRank.between(null, null)));
        for (int i = 0; i < 2_000; i++) {
            int at = random.nextInt(ranks.size() + 1);
            String rank = LexoRank.between(at == 0 ? null : ranks.get(at - 1), at == ranks.size() ? null : ranks.get(at));
            assertThat(rank).doesNotEndWith("0").matches("[0-9a-z]+");
            ranks.add(at, rank);
        }
        // Every insertion landed exactly where intended: the list is still sorted, with no duplicates.
        assertThat(ranks).isSorted().doesNotHaveDuplicates();
    }

    @Test
    void repeatedlySplittingOneGapGrowsRanksSlowly() {
        String low = "a00000";
        String high = "a00001";
        String rank = high;
        // Each split halves the gap; one base-36 digit holds ~5.2 halvings, so 60 splits add ~12 digits.
        for (int i = 0; i < 60; i++) {
            rank = LexoRank.between(low, rank); // always insert just above the same neighbour
            assertThat(rank.compareTo(low)).isPositive();
        }
        assertThat(rank.length()).isGreaterThan(LexoRank.MAX_LENGTH);
    }

    @Test
    void spacedRanksAreOrderedFixedWidthAndSplittable() {
        int count = 100_000;
        String previous = null;
        for (int i = 0; i < count; i += 997) {
            String rank = LexoRank.spaced(i, count);
            assertThat(rank).hasSize(LexoRank.WIDTH).doesNotEndWith("0");
            if (previous != null) {
                assertThat(rank).isGreaterThan(previous);
                assertBetween(previous, rank);
            }
            previous = rank;
        }
    }

    @Test
    void appendingKeepsRanksShort() {
        String rank = null;
        for (int i = 0; i < 10_000; i++) {
            String next = LexoRank.after(rank);
            if (rank != null) {
                assertThat(next).isGreaterThan(rank);
            }
            rank = next;
        }
        assertThat(rank).hasSize(LexoRank.WIDTH);
        // Also after the migration's 10-digit hex ranks, and after an already long rank.
        assertThat(LexoRank.after("00186a0000")).isGreaterThan("00186a0000").hasSize(LexoRank.WIDTH);
        assertThat(LexoRank.after("a0000000001")).isGreaterThan("a0000000001");
        assertThat(LexoRank.after("zzzzzz")).isGreaterThan("zzzzzz");
    }

    @Test
    void refusesReversedNeighbours() {
        assertThatThrownBy(() -> LexoRank.between("b", "a")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> LexoRank.between("a", "a")).isInstanceOf(IllegalArgumentException.class);
    }

    private static void assertBetween(String before, String after) {
        String rank = LexoRank.between(before, after);
        if (before != null) {
            assertThat(rank).isGreaterThan(before);
        }
        if (after != null) {
            assertThat(rank).isLessThan(after);
        }
    }
}
