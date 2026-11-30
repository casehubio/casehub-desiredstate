package io.casehub.desiredstate.goal.playbook;

import io.casehub.desiredstate.goal.AchieveAction;
import io.casehub.desiredstate.goal.ResolvedGoal;
import io.casehub.desiredstate.goal.ResolvedGoalGraph;

import java.util.ArrayList;
import java.util.List;

public class GoalPreFlightAdapter {

    public PreFlightSequence adapt(ResolvedGoalGraph graph) {
        List<PreFlightStep> steps = new ArrayList<>();

        for (ResolvedGoal resolved : graph.unsatisfied()) {
            for (AchieveAction action : resolved.definition().achieve()) {
                steps.add(new PreFlightStep(
                        resolved.name(),
                        action.stepType(),
                        action.params(),
                        action.condition()));
            }
        }

        return new PreFlightSequence(steps);
    }
}
