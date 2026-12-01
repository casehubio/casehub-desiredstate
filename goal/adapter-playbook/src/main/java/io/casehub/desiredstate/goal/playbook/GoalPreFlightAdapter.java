package io.casehub.desiredstate.goal.playbook;

import io.casehub.desiredstate.goal.ResolvedGoal;
import io.casehub.desiredstate.goal.ResolvedGoalGraph;
import io.casehub.yaml.step.catalog.ResolvedStep;

import java.util.ArrayList;
import java.util.List;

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

    private void collectPluginSteps(String goalName, ResolvedStep step, List<PreFlightStep> steps) {
        if (step instanceof ResolvedStep.PluginStep ps) {
            steps.add(new PreFlightStep(goalName, ps.name(), ps.params(),
                    (String) ps.decorators().get("when")));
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
}
