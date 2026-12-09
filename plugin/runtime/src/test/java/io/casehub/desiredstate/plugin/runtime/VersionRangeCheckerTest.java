package io.casehub.desiredstate.plugin.runtime;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class VersionRangeCheckerTest {

    @Test
    void closedOpenRange_includesLower() {
        assertThat(VersionRangeChecker.contains("[1.0,2.0)", "1.0")).isTrue();
    }

    @Test
    void closedOpenRange_includesMiddle() {
        assertThat(VersionRangeChecker.contains("[1.0,2.0)", "1.5.3")).isTrue();
    }

    @Test
    void closedOpenRange_excludesUpper() {
        assertThat(VersionRangeChecker.contains("[1.0,2.0)", "2.0")).isFalse();
    }

    @Test
    void closedOpenRange_excludesBelowLower() {
        assertThat(VersionRangeChecker.contains("[1.0,2.0)", "0.9")).isFalse();
    }

    @Test
    void openEndedRange_includesLower() {
        assertThat(VersionRangeChecker.contains("[1.2,)", "1.2")).isTrue();
    }

    @Test
    void openEndedRange_includesHighVersion() {
        assertThat(VersionRangeChecker.contains("[1.2,)", "5.0")).isTrue();
    }

    @Test
    void openEndedRange_excludesBelowLower() {
        assertThat(VersionRangeChecker.contains("[1.2,)", "1.1.9")).isFalse();
    }

    @Test
    void exactVersion_matches() {
        assertThat(VersionRangeChecker.contains("[1.0]", "1.0")).isTrue();
    }

    @Test
    void exactVersion_rejectsDifferent() {
        assertThat(VersionRangeChecker.contains("[1.0]", "1.1")).isFalse();
    }

    @Test
    void upperBoundedRange_includesBelow() {
        assertThat(VersionRangeChecker.contains("(,2.0)", "1.9.9")).isTrue();
    }

    @Test
    void upperBoundedRange_excludesUpper() {
        assertThat(VersionRangeChecker.contains("(,2.0)", "2.0")).isFalse();
    }

    @Test
    void openOpenRange_excludesLower() {
        assertThat(VersionRangeChecker.contains("(1.0,2.0)", "1.0")).isFalse();
    }

    @Test
    void openOpenRange_includesJustAboveLower() {
        assertThat(VersionRangeChecker.contains("(1.0,2.0)", "1.0.1")).isTrue();
    }

    @Test
    void openClosedRange_includesUpper() {
        assertThat(VersionRangeChecker.contains("(1.0,2.0]", "2.0")).isTrue();
    }


    @Test
    void snapshotVersionMatchesRange() {
        assertThat(VersionRangeChecker.contains("[0.1,1.0)", "0.4-SNAPSHOT")).isTrue();
    }

    @Test
    void qualifiedVersionExcludedByRange() {
        assertThat(VersionRangeChecker.contains("[1.0,2.0)", "0.4-SNAPSHOT")).isFalse();
    }

    @Test
    void betaVersionMatchesRange() {
        assertThat(VersionRangeChecker.contains("[1.0,2.0)", "1.5.0-beta1")).isTrue();
    }

    @Test
    void malformedRangeThrows() {
        assertThatThrownBy(() -> VersionRangeChecker.contains("not-a-range", "1.0"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("not-a-range");
    }

    @Test
    void emptyRangeThrows() {
        assertThatThrownBy(() -> VersionRangeChecker.contains("", "1.0"))
            .isInstanceOf(IllegalArgumentException.class);
    }
}
