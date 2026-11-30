package io.casehub.desiredstate.goal.runtime;

import io.casehub.desiredstate.goal.GoalPlanner;
import io.casehub.desiredstate.goal.GoalRegistry;
import io.casehub.desiredstate.goal.InMemoryGoalRegistry;
import io.casehub.desiredstate.goal.resolver.BackwardChainingGoalPlanner;
import io.quarkus.arc.DefaultBean;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;

@ApplicationScoped
public class GoalRuntimeBeans {

    @Produces
    @DefaultBean
    @ApplicationScoped
    public GoalPlanner goalPlanner() {
        return new BackwardChainingGoalPlanner();
    }

    @Produces
    @DefaultBean
    @ApplicationScoped
    public GoalRegistry goalRegistry() {
        return new InMemoryGoalRegistry();
    }
}
