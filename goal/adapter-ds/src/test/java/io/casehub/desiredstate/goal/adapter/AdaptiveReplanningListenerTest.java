package io.casehub.desiredstate.goal.adapter;

import io.casehub.desiredstate.api.ActualState;
import io.casehub.desiredstate.api.CompilationResult;
import io.casehub.desiredstate.api.DesiredStateGraph;
import io.casehub.desiredstate.api.DesiredStateGraphFactory;
import io.casehub.desiredstate.api.NodeId;
import io.casehub.desiredstate.api.NodeStatus;
import io.casehub.desiredstate.goal.GoalDefinition;
import io.casehub.desiredstate.goal.GoalPlanner;
import io.casehub.desiredstate.goal.GoalRequirement;
import io.casehub.desiredstate.goal.GoalStateEvaluator;
import io.casehub.desiredstate.goal.InMemoryGoalRegistry;
import io.casehub.desiredstate.goal.PlanningMode;
import io.casehub.desiredstate.goal.ResolvedGoal;
import io.casehub.desiredstate.goal.ResolvedGoalGraph;
import io.casehub.desiredstate.runtime.DefaultDesiredStateGraphFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class AdaptiveReplanningListenerTest {

    private final DesiredStateGraphFactory graphFactory = new DefaultDesiredStateGraphFactory();
    private final GoalGraphCompiler compiler = new GoalGraphCompiler();
    private InMemoryGoalRegistry registry;
    private Set<String> satisfiedGoals;
    private GoalStateEvaluator evaluator;
    private List<CompilationResult> updatedResults;
    private RecordingPlanner planner;

    @BeforeEach
    void setUp() {
        registry = new InMemoryGoalRegistry();
        satisfiedGoals = new java.util.HashSet<>();
        evaluator = goal -> satisfiedGoals.contains(goal.name());
        updatedResults = new ArrayList<>();
        planner = new RecordingPlanner();
    }

    @Test
    void noUpdateWhenPlanningModeIsStatic() {
        registry.register(GoalDefinition.builder("a").build());

        var listener = new AdaptiveReplanningListener(
                planner, registry, evaluator, compiler, graphFactory,
                PlanningMode.STATIC, "target-goal",
                (tenancyId, result) -> updatedResults.add(result));

        DesiredStateGraph graph = compileGraph("a");
        ActualState actual = new ActualState(Map.of(
                NodeId.of("a"), NodeStatus.PRESENT));

        listener.onReconciliationCycleCompleted("t1", graph, actual);

        assertThat(updatedResults).isEmpty();
        assertThat(planner.planCount).isZero();
    }

    @Test
    void noUpdateWhenNoGoalsBecamePresent() {
        registry.register(GoalDefinition.builder("a")
                .requires(List.of(GoalRequirement.named("b")))
                .build());
        registry.register(GoalDefinition.builder("b").build());

        var listener = new AdaptiveReplanningListener(
                planner, registry, evaluator, compiler, graphFactory,
                PlanningMode.ADAPTIVE, "a",
                (tenancyId, result) -> updatedResults.add(result));

        DesiredStateGraph graph = compileGraph("a", "b");
        ActualState actual = new ActualState(Map.of(
                NodeId.of("a"), NodeStatus.ABSENT,
                NodeId.of("b"), NodeStatus.ABSENT));

        listener.onReconciliationCycleCompleted("t1", graph, actual);

        assertThat(updatedResults).isEmpty();
    }

    @Test
    void replansWhenGoalBecomesPresent() {
        registry.register(GoalDefinition.builder("a")
                .requires(List.of(GoalRequirement.named("b")))
                .build());
        registry.register(GoalDefinition.builder("b").build());

        planner.nextResult = new ResolvedGoalGraph(
                List.of(new ResolvedGoal(registry.resolve("a").orElseThrow(), false)),
                List.of());

        var listener = new AdaptiveReplanningListener(
                planner, registry, evaluator, compiler, graphFactory,
                PlanningMode.ADAPTIVE, "a",
                (tenancyId, result) -> updatedResults.add(result));

        DesiredStateGraph graph = compileGraph("a", "b");
        satisfiedGoals.add("b");
        ActualState actual = new ActualState(Map.of(
                NodeId.of("a"), NodeStatus.ABSENT,
                NodeId.of("b"), NodeStatus.PRESENT));

        listener.onReconciliationCycleCompleted("t1", graph, actual);

        assertThat(planner.planCount).isEqualTo(1);
        assertThat(updatedResults).hasSize(1);
        CompilationResult.SingleGraph sg = (CompilationResult.SingleGraph) updatedResults.getFirst();
        assertThat(sg.graph().nodes()).containsKey(NodeId.of("a"));
        assertThat(sg.graph().nodes()).doesNotContainKey(NodeId.of("b"));
    }

    @Test
    void noUpdateWhenReplanProducesSameGraph() {
        registry.register(GoalDefinition.builder("a")
                .requires(List.of(GoalRequirement.named("b")))
                .build());
        registry.register(GoalDefinition.builder("b").build());

        planner.nextResult = new ResolvedGoalGraph(
                List.of(
                        new ResolvedGoal(registry.resolve("b").orElseThrow(), false),
                        new ResolvedGoal(registry.resolve("a").orElseThrow(), false)),
                List.of(new io.casehub.desiredstate.goal.GoalEdge("b", "a", GoalRequirement.named("b"))));

        var listener = new AdaptiveReplanningListener(
                planner, registry, evaluator, compiler, graphFactory,
                PlanningMode.ADAPTIVE, "a",
                (tenancyId, result) -> updatedResults.add(result));

        DesiredStateGraph graph = compileGraph("a", "b");
        ActualState actual = new ActualState(Map.of(
                NodeId.of("a"), NodeStatus.ABSENT,
                NodeId.of("b"), NodeStatus.PRESENT));

        listener.onReconciliationCycleCompleted("t1", graph, actual);

        assertThat(planner.planCount).isEqualTo(1);
        assertThat(updatedResults).isEmpty();
    }

    @Test
    void tracksAchievedGoalsBetweenCycles() {
        registry.register(GoalDefinition.builder("a")
                .requires(List.of(GoalRequirement.named("b")))
                .build());
        registry.register(GoalDefinition.builder("b")
                .requires(List.of(GoalRequirement.named("c")))
                .build());
        registry.register(GoalDefinition.builder("c").build());

        var listener = new AdaptiveReplanningListener(
                planner, registry, evaluator, compiler, graphFactory,
                PlanningMode.ADAPTIVE, "a",
                (tenancyId, result) -> updatedResults.add(result));

        DesiredStateGraph graph = compileGraph("a", "b", "c");

        satisfiedGoals.add("c");
        planner.nextResult = new ResolvedGoalGraph(
                List.of(
                        new ResolvedGoal(registry.resolve("b").orElseThrow(), false),
                        new ResolvedGoal(registry.resolve("a").orElseThrow(), false)),
                List.of(new io.casehub.desiredstate.goal.GoalEdge("b", "a", GoalRequirement.named("b"))));

        listener.onReconciliationCycleCompleted("t1", graph, new ActualState(Map.of(
                NodeId.of("a"), NodeStatus.ABSENT,
                NodeId.of("b"), NodeStatus.ABSENT,
                NodeId.of("c"), NodeStatus.PRESENT)));

        assertThat(planner.planCount).isEqualTo(1);
        assertThat(updatedResults).hasSize(1);

        // Second cycle — b becomes present, should trigger another replan
        DesiredStateGraph updatedGraph = ((CompilationResult.SingleGraph) updatedResults.getFirst()).graph();
        satisfiedGoals.add("b");
        planner.nextResult = new ResolvedGoalGraph(
                List.of(new ResolvedGoal(registry.resolve("a").orElseThrow(), false)),
                List.of());

        listener.onReconciliationCycleCompleted("t1", updatedGraph, new ActualState(Map.of(
                NodeId.of("a"), NodeStatus.ABSENT,
                NodeId.of("b"), NodeStatus.PRESENT)));

        assertThat(planner.planCount).isEqualTo(2);
        assertThat(updatedResults).hasSize(2);
    }

    @Test
    void stopsReplanningWhenTargetGoalIsPresent() {
        registry.register(GoalDefinition.builder("a").build());

        var listener = new AdaptiveReplanningListener(
                planner, registry, evaluator, compiler, graphFactory,
                PlanningMode.ADAPTIVE, "a",
                (tenancyId, result) -> updatedResults.add(result));

        DesiredStateGraph graph = compileGraph("a");
        satisfiedGoals.add("a");
        ActualState actual = new ActualState(Map.of(
                NodeId.of("a"), NodeStatus.PRESENT));

        listener.onReconciliationCycleCompleted("t1", graph, actual);

        assertThat(planner.planCount).isZero();
        assertThat(updatedResults).isEmpty();
    }

    private DesiredStateGraph compileGraph(String... unsatisfiedGoalNames) {
        List<ResolvedGoal> goals = new ArrayList<>();
        List<io.casehub.desiredstate.goal.GoalEdge> edges = new ArrayList<>();
        for (String name : unsatisfiedGoalNames) {
            GoalDefinition def = registry.resolve(name).orElseThrow();
            goals.add(new ResolvedGoal(def, false));
            for (GoalRequirement req : def.requires()) {
                if (req instanceof GoalRequirement.Named named) {
                    edges.add(new io.casehub.desiredstate.goal.GoalEdge(named.goalName(), name, named));
                }
            }
        }
        ResolvedGoalGraph resolved = new ResolvedGoalGraph(goals, edges);
        CompilationResult result = compiler.compile(resolved, graphFactory);
        return ((CompilationResult.SingleGraph) result).graph();
    }

    private static class RecordingPlanner implements GoalPlanner {
        int planCount;
        ResolvedGoalGraph nextResult;

        @Override
        public ResolvedGoalGraph plan(String targetGoal,
                                       io.casehub.desiredstate.goal.GoalRegistry registry,
                                       GoalStateEvaluator state) {
            planCount++;
            return nextResult;
        }
    }
}
