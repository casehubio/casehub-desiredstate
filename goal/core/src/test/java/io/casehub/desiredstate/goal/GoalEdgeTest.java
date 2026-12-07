package io.casehub.desiredstate.goal;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class GoalEdgeTest {

    @Test
    void edgeWithDestructiveConsumeCausesCascade() {
        var edge = new GoalEdge("parent", "child",
                GoalRequirement.named("parent", List.of(
                        new ConsumedOutput("provider", ImpactKind.DESTRUCTIVE))));
        assertTrue(edge.causesCascade());
        assertEquals(1, edge.consumes().size());
        assertEquals("provider", edge.consumes().getFirst().outputName());
    }

    @Test
    void edgeWithEmptyConsumesDoesNotCascade() {
        var edge = new GoalEdge("parent", "child",
                GoalRequirement.named("parent"));
        assertFalse(edge.causesCascade());
        assertTrue(edge.consumes().isEmpty());
    }

    @Test
    void edgeWithOnlyNoneImpactDoesNotCascade() {
        var edge = new GoalEdge("parent", "child",
                GoalRequirement.named("parent", List.of(
                        new ConsumedOutput("port", ImpactKind.NONE))));
        assertFalse(edge.causesCascade());
    }

    @Test
    void edgeWithCheckImpactCausesCascade() {
        var edge = new GoalEdge("parent", "child",
                GoalRequirement.named("parent", List.of(
                        new ConsumedOutput("number", ImpactKind.CHECK))));
        assertTrue(edge.causesCascade());
    }

    @Test
    void capabilityEdgeExposesConsumes() {
        var edge = new GoalEdge("parent", "child",
                GoalRequirement.capability("signal-number", null, List.of(
                        new ConsumedOutput("provider", ImpactKind.DESTRUCTIVE),
                        new ConsumedOutput("number", ImpactKind.CHECK))));
        assertEquals(2, edge.consumes().size());
        assertTrue(edge.causesCascade());
    }

    @Test
    void invalidationResultHasInvalidations() {
        var result = new InvalidationResult(Set.of("goal-a", "goal-b"), false);
        assertTrue(result.hasInvalidations());
        assertFalse(result.abortedToFullReplan());
    }

    @Test
    void emptyInvalidationResult() {
        var result = new InvalidationResult(Set.of(), false);
        assertFalse(result.hasInvalidations());
    }
}
