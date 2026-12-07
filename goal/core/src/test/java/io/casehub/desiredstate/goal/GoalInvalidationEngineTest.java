package io.casehub.desiredstate.goal;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class GoalInvalidationEngineTest {
    private final GoalInvalidationEngine engine =
            new GoalInvalidationEngine(new GoalInvalidationCheckRegistry(List.of()));

    private static GoalDefinition goal(String name) {
        return GoalDefinition.builder(name).build();
    }

    private static GoalDefinition goal(String name, String... outputs) {
        return GoalDefinition.builder(name)
                .outputs(Arrays.stream(outputs).map(GoalOutput::new).toList())
                .build();
    }

    @Nested class SimpleChain {
        @Test
        void parentChangeInvalidatesDestructiveChild() {
            var graph = new ResolvedGoalGraph(
                    List.of(new ResolvedGoal(goal("a", "port"), true),
                            new ResolvedGoal(goal("b"), false)),
                    List.of(new GoalEdge("a", "b",
                            GoalRequirement.named("a", List.of(
                                    new ConsumedOutput("port", ImpactKind.DESTRUCTIVE))))));

            var result = engine.invalidate("a",
                    Resolution.of("old-provider", Map.of("port", 5432)),
                    Resolution.of("new-provider", Map.of("port", 5433)),
                    graph);

            assertTrue(result.hasInvalidations());
            assertTrue(result.invalidatedGoals().contains("b"));
        }

        @Test
        void chainCascadesThroughMultipleLevels() {
            var graph = new ResolvedGoalGraph(
                    List.of(new ResolvedGoal(goal("a", "port"), true),
                            new ResolvedGoal(goal("b", "url"), false),
                            new ResolvedGoal(goal("c"), false)),
                    List.of(
                            new GoalEdge("a", "b", GoalRequirement.named("a", List.of(
                                    new ConsumedOutput("port", ImpactKind.DESTRUCTIVE)))),
                            new GoalEdge("b", "c", GoalRequirement.named("b", List.of(
                                    new ConsumedOutput("url", ImpactKind.DESTRUCTIVE))))));

            var result = engine.invalidate("a",
                    Resolution.of("old"), Resolution.of("new"), graph);

            assertEquals(Set.of("b", "c"), result.invalidatedGoals());
        }
    }

    @Nested class EmptyConsumes {
        @Test
        void orderingOnlyEdgeDoesNotCascade() {
            var graph = new ResolvedGoalGraph(
                    List.of(new ResolvedGoal(goal("a"), true),
                            new ResolvedGoal(goal("b"), false)),
                    List.of(new GoalEdge("a", "b", GoalRequirement.named("a"))));

            var result = engine.invalidate("a",
                    Resolution.of("old"), Resolution.of("new"), graph);

            assertFalse(result.hasInvalidations());
        }
    }

    @Nested class NoneImpact {
        @Test
        void noneImpactDoesNotTriggerCascade() {
            var graph = new ResolvedGoalGraph(
                    List.of(new ResolvedGoal(goal("a", "port"), true),
                            new ResolvedGoal(goal("b"), false)),
                    List.of(new GoalEdge("a", "b",
                            GoalRequirement.named("a", List.of(
                                    new ConsumedOutput("port", ImpactKind.NONE))))));

            var result = engine.invalidate("a",
                    Resolution.of("old", Map.of("port", 5432)),
                    Resolution.of("new", Map.of("port", 5433)),
                    graph);

            assertFalse(result.hasInvalidations());
        }
    }

    @Nested class OutputPrecision {
        @Test
        void unchangedOutputDoesNotTriggerCascade() {
            var graph = new ResolvedGoalGraph(
                    List.of(new ResolvedGoal(goal("a", "port", "host"), true),
                            new ResolvedGoal(goal("b"), false)),
                    List.of(new GoalEdge("a", "b",
                            GoalRequirement.named("a", List.of(
                                    new ConsumedOutput("port", ImpactKind.DESTRUCTIVE))))));

            var result = engine.invalidate("a",
                    Resolution.of("same", Map.of("port", 5432, "host", "old.example.com")),
                    Resolution.of("same", Map.of("port", 5432, "host", "new.example.com")),
                    graph);

            assertFalse(result.hasInvalidations());
        }
    }

    @Nested class CheckImpact {
        @Test
        void checkPassStopsCascade() {
            GoalInvalidationCheck alwaysValid = new GoalInvalidationCheck() {
                @Override
                public boolean isInvalidated(String goalName, Set<String> changedOutputs,
                                              Map<String, Object> oldValues, Map<String, Object> newValues) {
                    return false;
                }
                @Override
                public Set<String> handledGoals() { return Set.of("b"); }
            };
            var engineWithCheck = new GoalInvalidationEngine(
                    new GoalInvalidationCheckRegistry(List.of(alwaysValid)));

            var graph = new ResolvedGoalGraph(
                    List.of(new ResolvedGoal(goal("a", "number"), true),
                            new ResolvedGoal(goal("b"), false)),
                    List.of(new GoalEdge("a", "b",
                            GoalRequirement.named("a", List.of(
                                    new ConsumedOutput("number", ImpactKind.CHECK))))));

            var result = engineWithCheck.invalidate("a",
                    Resolution.of("same", Map.of("number", "+1234")),
                    Resolution.of("same", Map.of("number", "+5678")),
                    graph);

            assertFalse(result.hasInvalidations());
        }

        @Test
        void checkFailCascades() {
            var graph = new ResolvedGoalGraph(
                    List.of(new ResolvedGoal(goal("a", "number"), true),
                            new ResolvedGoal(goal("b"), false)),
                    List.of(new GoalEdge("a", "b",
                            GoalRequirement.named("a", List.of(
                                    new ConsumedOutput("number", ImpactKind.CHECK))))));

            var result = engine.invalidate("a",
                    Resolution.of("same", Map.of("number", "+1234")),
                    Resolution.of("same", Map.of("number", "+5678")),
                    graph);

            assertTrue(result.hasInvalidations());
            assertTrue(result.invalidatedGoals().contains("b"));
        }
    }

    @Nested class DiamondDependency {
        @Test
        void diamondInvalidatesSharedChildOnce() {
            var graph = new ResolvedGoalGraph(
                    List.of(new ResolvedGoal(goal("a", "out"), true),
                            new ResolvedGoal(goal("b", "out"), false),
                            new ResolvedGoal(goal("c", "out"), false),
                            new ResolvedGoal(goal("d"), false)),
                    List.of(
                            new GoalEdge("a", "b", GoalRequirement.named("a", List.of(new ConsumedOutput("out", ImpactKind.DESTRUCTIVE)))),
                            new GoalEdge("a", "c", GoalRequirement.named("a", List.of(new ConsumedOutput("out", ImpactKind.DESTRUCTIVE)))),
                            new GoalEdge("b", "d", GoalRequirement.named("b", List.of(new ConsumedOutput("out", ImpactKind.DESTRUCTIVE)))),
                            new GoalEdge("c", "d", GoalRequirement.named("c", List.of(new ConsumedOutput("out", ImpactKind.DESTRUCTIVE))))));

            var result = engine.invalidate("a",
                    Resolution.of("old"), Resolution.of("new"), graph);

            assertEquals(Set.of("b", "c", "d"), result.invalidatedGoals());
        }
    }

    @Nested class AbortThreshold {
        @Test
        void abortWhenCascadeTouchesMoreThanHalfOfGraph() {
            var goals = List.of(
                    new ResolvedGoal(goal("g1", "out"), true),
                    new ResolvedGoal(goal("g2", "out"), false),
                    new ResolvedGoal(goal("g3", "out"), false),
                    new ResolvedGoal(goal("g4", "out"), false),
                    new ResolvedGoal(goal("g5"), false));
            var edges = List.of(
                    new GoalEdge("g1", "g2", GoalRequirement.named("g1", List.of(new ConsumedOutput("out", ImpactKind.DESTRUCTIVE)))),
                    new GoalEdge("g2", "g3", GoalRequirement.named("g2", List.of(new ConsumedOutput("out", ImpactKind.DESTRUCTIVE)))),
                    new GoalEdge("g3", "g4", GoalRequirement.named("g3", List.of(new ConsumedOutput("out", ImpactKind.DESTRUCTIVE)))),
                    new GoalEdge("g4", "g5", GoalRequirement.named("g4", List.of(new ConsumedOutput("out", ImpactKind.DESTRUCTIVE)))));
            var graph = new ResolvedGoalGraph(goals, edges);

            var result = engine.invalidate("g1",
                    Resolution.of("old"), Resolution.of("new"), graph);

            assertTrue(result.abortedToFullReplan());
        }

        @Test
        void smallCascadeDoesNotAbort() {
            var goals = List.of(
                    new ResolvedGoal(goal("g1", "out"), true),
                    new ResolvedGoal(goal("g2"), false),
                    new ResolvedGoal(goal("g3"), false),
                    new ResolvedGoal(goal("g4"), false),
                    new ResolvedGoal(goal("g5"), false));
            var edges = List.of(
                    new GoalEdge("g1", "g2", GoalRequirement.named("g1", List.of(new ConsumedOutput("out", ImpactKind.DESTRUCTIVE)))));
            var graph = new ResolvedGoalGraph(goals, edges);

            var result = engine.invalidate("g1",
                    Resolution.of("old"), Resolution.of("new"), graph);

            assertFalse(result.abortedToFullReplan());
            assertEquals(Set.of("g2"), result.invalidatedGoals());
        }
    }

    @Nested class ProviderChange {
        @Test
        void providerChangeTreatsAllOutputsAsChanged() {
            var graph = new ResolvedGoalGraph(
                    List.of(new ResolvedGoal(goal("a", "port", "host"), true),
                            new ResolvedGoal(goal("b"), false)),
                    List.of(new GoalEdge("a", "b",
                            GoalRequirement.named("a", List.of(
                                    new ConsumedOutput("port", ImpactKind.DESTRUCTIVE))))));

            var result = engine.invalidate("a",
                    Resolution.of("provider-1", Map.of("port", 5432, "host", "old.com")),
                    Resolution.of("provider-2", Map.of("port", 5432, "host", "old.com")),
                    graph);

            assertTrue(result.hasInvalidations());
        }
    }
}
