package io.casehub.desiredstate.goal.adapter;

import io.casehub.desiredstate.api.CompilationResult;
import io.casehub.desiredstate.api.Dependency;
import io.casehub.desiredstate.api.DesiredNode;
import io.casehub.desiredstate.api.DesiredStateGraphFactory;
import io.casehub.desiredstate.api.GoalCompiler;
import io.casehub.desiredstate.api.HumanGating;
import io.casehub.desiredstate.api.NodeId;
import io.casehub.desiredstate.goal.ResolvedGoal;
import io.casehub.desiredstate.goal.ResolvedGoalGraph;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class GoalGraphCompiler implements GoalCompiler<ResolvedGoalGraph> {

    @Override
    public CompilationResult compile(ResolvedGoalGraph goals, DesiredStateGraphFactory factory) {
        List<DesiredNode> nodes = new ArrayList<>();
        Set<Dependency> dependencies = new HashSet<>();

        for (ResolvedGoal resolved : goals.goals()) {
            if (resolved.alreadySatisfied()) continue;

            NodeId nodeId = NodeId.of(resolved.name());
            GoalNodeSpec spec = new GoalNodeSpec(resolved.definition());
            nodes.add(new DesiredNode(nodeId, spec, resolved.definition().humanGating()));

            for (String depName : goals.dependenciesOf(resolved.name())) {
                if (goals.goals().stream().anyMatch(g -> g.name().equals(depName) && !g.alreadySatisfied())) {
                    dependencies.add(new Dependency(nodeId, NodeId.of(depName)));
                }
            }
        }

        return CompilationResult.single(factory.of(nodes, dependencies));
    }
}
