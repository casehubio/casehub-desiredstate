package io.casehub.desiredstate.goal.playbook;

import io.casehub.desiredstate.goal.GoalEdge;
import io.casehub.desiredstate.goal.ResolvedGoal;
import io.casehub.desiredstate.goal.ResolvedGoalGraph;
import io.casehub.yaml.step.catalog.ResolvedStep;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class GoalPreFlightAdapter {

    public PreFlightSequence adapt(ResolvedGoalGraph graph) {
        List<PreFlightStep> steps = new ArrayList<>();

        for (ResolvedGoal resolved : graph.unsatisfied()) {
            for (ResolvedStep step : resolved.definition().achieve()) {
                collectPluginSteps(resolved.name(), step, steps);
            }
        }

        return new PreFlightSequence(steps);
    }

    public PreFlightSequence adaptRoots(ResolvedGoalGraph graph) {
        Set<String> children = new HashSet<>();
        for (GoalEdge edge : graph.edges()) {
            children.add(edge.child());
        }

        List<PreFlightStep> steps = new ArrayList<>();
        for (ResolvedGoal resolved : graph.unsatisfied()) {
            if (children.contains(resolved.name())) {
                boolean allDepsSatisfied = graph.dependenciesOf(resolved.name()).stream()
                        .allMatch(dep -> graph.goals().stream()
                                .anyMatch(g -> g.name().equals(dep) && g.alreadySatisfied()));
                if (!allDepsSatisfied) continue;
            }
            for (ResolvedStep step : resolved.definition().achieve()) {
                collectPluginSteps(resolved.name(), step, steps);
            }
        }

        return new PreFlightSequence(steps);
    }

    private void collectPluginSteps(String goalName, ResolvedStep step, List<PreFlightStep> steps) {
        if (step instanceof ResolvedStep.PluginStep ps) {
            steps.add(new PreFlightStep(goalName, ps.name(), ps.params(),
                    (String) ps.decorators().get("when"),
                    extractFailureHandler(ps.decorators())));
        } else if (step instanceof ResolvedStep.BlockStep bs) {
            bs.steps().forEach(s -> collectPluginSteps(goalName, s, steps));
        } else if (step instanceof ResolvedStep.IfElseStep ie) {
            ie.thenSteps().forEach(s -> collectPluginSteps(goalName, s, steps));
            ie.elseSteps().forEach(s -> collectPluginSteps(goalName, s, steps));
        } else if (step instanceof ResolvedStep.ParallelStep par) {
            par.steps().forEach(s -> collectPluginSteps(goalName, s, steps));
        } else if (step instanceof ResolvedStep.TryCatchFinallyStep tcf) {
            tcf.trySteps().forEach(s -> collectPluginSteps(goalName, s, steps));
            tcf.catchSteps().forEach(s -> collectPluginSteps(goalName, s, steps));
            tcf.finallySteps().forEach(s -> collectPluginSteps(goalName, s, steps));
        } else if (step instanceof ResolvedStep.MatchStep ms) {
            ms.cases().forEach(c -> c.steps().forEach(s -> collectPluginSteps(goalName, s, steps)));
        } else if (step instanceof ResolvedStep.SelectStep ss) {
            ss.branches().forEach(b -> b.steps().forEach(s -> collectPluginSteps(goalName, s, steps)));
        } else if (step instanceof ResolvedStep.RaceStep rs) {
            rs.branches().forEach(s -> collectPluginSteps(goalName, s, steps));
        }
    }

    @SuppressWarnings("unchecked")
    private PreFlightStep.FailureHandler extractFailureHandler(Map<String, Object> decorators) {
        var onFailure = decorators.get("on-failure");
        if (!(onFailure instanceof Map<?, ?> failureMap) || failureMap.isEmpty()) {
            return null;
        }
        var entry = ((Map<String, Object>) failureMap).entrySet().iterator().next();
        var params = entry.getValue() instanceof Map<?, ?>
                ? (Map<String, Object>) entry.getValue()
                : Map.<String, Object>of();
        return new PreFlightStep.FailureHandler(entry.getKey(), params);
    }
}
