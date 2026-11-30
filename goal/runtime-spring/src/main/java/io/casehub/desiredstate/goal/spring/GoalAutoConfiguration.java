package io.casehub.desiredstate.goal.spring;

import io.casehub.desiredstate.goal.GoalPlanner;
import io.casehub.desiredstate.goal.GoalRegistry;
import io.casehub.desiredstate.goal.InMemoryGoalRegistry;
import io.casehub.desiredstate.goal.resolver.BackwardChainingGoalPlanner;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration
public class GoalAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public GoalPlanner goalPlanner() {
        return new BackwardChainingGoalPlanner();
    }

    @Bean
    @ConditionalOnMissingBean
    public GoalRegistry goalRegistry() {
        return new InMemoryGoalRegistry();
    }
}
