package io.casehub.desiredstate.goal.annotation;

import io.casehub.desiredstate.goal.ConditionProbe;
import io.casehub.desiredstate.goal.ConsumedOutput;
import io.casehub.desiredstate.goal.GoalDefinition;
import io.casehub.desiredstate.goal.GoalOutput;
import io.casehub.desiredstate.goal.GoalRequirement;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class GoalAnnotationScanner {

    public GoalDefinition scan(Class<?> goalClass) {
        Goal goal = goalClass.getAnnotation(Goal.class);
        if (goal == null) {
            throw new IllegalArgumentException(goalClass.getName() + " is not annotated with @Goal");
        }

        GoalDefinition.Builder builder = GoalDefinition.builder(goal.value())
                .description(goal.description())
                .priority(goal.priority());

        Provides provides = goalClass.getAnnotation(Provides.class);
        if (provides != null) {
            builder.provides(Set.copyOf(Arrays.asList(provides.value())));
        }

        Outputs outputs = goalClass.getAnnotation(Outputs.class);
        if (outputs != null) {
            builder.outputs(Arrays.stream(outputs.value()).map(GoalOutput::new).toList());
        }

        Requires requires = goalClass.getAnnotation(Requires.class);
        Consumes[] consumesAnnotations = goalClass.getAnnotationsByType(Consumes.class);
        Map<String, List<ConsumedOutput>> consumesByReq = new LinkedHashMap<>();
        for (Consumes c : consumesAnnotations) {
            consumesByReq.computeIfAbsent(c.requirement(), k -> new ArrayList<>())
                         .add(new ConsumedOutput(c.output(), c.impact()));
        }
        if (requires != null) {
            List<GoalRequirement> reqs = new ArrayList<>();
            for (String req : requires.value()) {
                List<ConsumedOutput> consumes = consumesByReq.getOrDefault(req, List.of());
                reqs.add(GoalRequirement.named(req, consumes));
            }
            builder.requires(reqs);
        }

        SatisfiedWhen satisfiedWhen = goalClass.getAnnotation(SatisfiedWhen.class);
        if (satisfiedWhen != null) {
            Map<String, Object> params = parseParams(satisfiedWhen.params());
            builder.satisfiedWhen(List.of(ConditionProbe.of(satisfiedWhen.step(), params)));
        }

        return builder.build();
    }

    private static Map<String, Object> parseParams(String[] params) {
        if (params.length == 0) return Map.of();
        Map<String, Object> result = new LinkedHashMap<>();
        for (String param : params) {
            int eq = param.indexOf('=');
            if (eq > 0) {
                result.put(param.substring(0, eq).strip(), param.substring(eq + 1).strip());
            }
        }
        return result;
    }
}
