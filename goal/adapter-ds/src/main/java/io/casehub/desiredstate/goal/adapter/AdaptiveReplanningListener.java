package io.casehub.desiredstate.goal.adapter;

import io.casehub.desiredstate.api.ActualState;
import io.casehub.desiredstate.api.CompilationResult;
import io.casehub.desiredstate.api.DesiredStateGraph;
import io.casehub.desiredstate.api.DesiredStateGraphFactory;
import io.casehub.desiredstate.api.GlobalReconciliationListener;
import io.casehub.desiredstate.api.NodeId;
import io.casehub.desiredstate.api.NodeStatus;
import io.casehub.desiredstate.goal.GoalPlanner;
import io.casehub.desiredstate.goal.GoalRegistry;
import io.casehub.desiredstate.goal.GoalStateEvaluator;
import io.casehub.desiredstate.goal.PlanningMode;
import io.casehub.desiredstate.goal.ResolvedGoalGraph;

import java.util.HashSet;
import java.util.Set;
import java.util.function.BiConsumer;

public class AdaptiveReplanningListener implements GlobalReconciliationListener {

    private final GoalPlanner planner;
    private final GoalRegistry registry;
    private final GoalStateEvaluator evaluator;
    private final GoalGraphCompiler compiler;
    private final DesiredStateGraphFactory graphFactory;
    private final PlanningMode planningMode;
    private final String targetGoal;
    private final BiConsumer<String, CompilationResult> desiredStateUpdater;
    private final Set<NodeId> previouslyPresent = new HashSet<>();

    public AdaptiveReplanningListener(GoalPlanner planner,
                                      GoalRegistry registry,
                                      GoalStateEvaluator evaluator,
                                      GoalGraphCompiler compiler,
                                      DesiredStateGraphFactory graphFactory,
                                      PlanningMode planningMode,
                                      String targetGoal,
                                      BiConsumer<String, CompilationResult> desiredStateUpdater) {
        this.planner = planner;
        this.registry = registry;
        this.evaluator = evaluator;
        this.compiler = compiler;
        this.graphFactory = graphFactory;
        this.planningMode = planningMode;
        this.targetGoal = targetGoal;
        this.desiredStateUpdater = desiredStateUpdater;
    }

    @Override
    public void onReconciliationCycleCompleted(String tenancyId,
                                                DesiredStateGraph desired,
                                                ActualState actual) {
        if (planningMode != PlanningMode.ADAPTIVE) {
            return;
        }

        if (actual.statusOf(NodeId.of(targetGoal))
                .filter(s -> s == NodeStatus.PRESENT)
                .isPresent()) {
            return;
        }

        Set<NodeId> nowPresent = new HashSet<>();
        for (var entry : actual.statuses().entrySet()) {
            if (entry.getValue() == NodeStatus.PRESENT) {
                nowPresent.add(entry.getKey());
            }
        }

        boolean newlyAchieved = false;
        for (NodeId id : nowPresent) {
            if (!previouslyPresent.contains(id) && desired.nodes().containsKey(id)) {
                newlyAchieved = true;
                break;
            }
        }
        previouslyPresent.clear();
        previouslyPresent.addAll(nowPresent);

        if (!newlyAchieved) {
            return;
        }

        ResolvedGoalGraph newPlan = planner.plan(targetGoal, registry, evaluator);
        CompilationResult newResult = compiler.compile(newPlan, graphFactory);

        if (newResult instanceof CompilationResult.SingleGraph sg) {
            if (graphsDiffer(desired, sg.graph())) {
                desiredStateUpdater.accept(tenancyId, newResult);
            }
        }
    }

    private static boolean graphsDiffer(DesiredStateGraph current, DesiredStateGraph candidate) {
        return !current.nodes().keySet().equals(candidate.nodes().keySet());
    }
}
