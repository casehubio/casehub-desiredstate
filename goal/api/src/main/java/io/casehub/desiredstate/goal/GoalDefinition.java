package io.casehub.desiredstate.goal;

import io.casehub.desiredstate.api.HumanGating;
import io.casehub.yaml.step.catalog.ResolvedStep;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public record GoalDefinition(
        String name,
        String description,
        Set<String> provides,
        List<GoalRequirement> requires,
        List<ConditionProbe> satisfiedWhen,
        List<ResolvedStep> achieve,
        Map<String, Object> metadata,
        int priority,
        String forEach,
        HumanGating humanGating,
        List<GoalOutput> outputs,
        List<ResolvedStep> rollback) {

    public GoalDefinition(String name, String description, Set<String> provides,
                          List<GoalRequirement> requires, List<ConditionProbe> satisfiedWhen,
                          List<ResolvedStep> achieve, Map<String, Object> metadata, int priority) {
        this(name, description, provides, requires, satisfiedWhen, achieve, metadata, priority, null, HumanGating.NONE, List.of(), List.of());
    }

    public GoalDefinition(String name, String description, Set<String> provides,
                          List<GoalRequirement> requires, List<ConditionProbe> satisfiedWhen,
                          List<ResolvedStep> achieve, Map<String, Object> metadata, int priority,
                          String forEach) {
        this(name, description, provides, requires, satisfiedWhen, achieve, metadata, priority, forEach, HumanGating.NONE, List.of(), List.of());
    }

    public GoalDefinition(String name, String description, Set<String> provides,
                          List<GoalRequirement> requires, List<ConditionProbe> satisfiedWhen,
                          List<ResolvedStep> achieve, Map<String, Object> metadata, int priority,
                          String forEach, HumanGating humanGating) {
        this(name, description, provides, requires, satisfiedWhen, achieve, metadata, priority, forEach, humanGating, List.of(), List.of());
    }

    public GoalDefinition(String name, String description, Set<String> provides,
                          List<GoalRequirement> requires, List<ConditionProbe> satisfiedWhen,
                          List<ResolvedStep> achieve, Map<String, Object> metadata, int priority,
                          String forEach, HumanGating humanGating, List<GoalOutput> outputs) {
        this(name, description, provides, requires, satisfiedWhen, achieve, metadata, priority, forEach, humanGating, outputs, List.of());
    }

    public GoalDefinition {
        Objects.requireNonNull(name, "Goal name must not be null");
        if (description == null) {description = "";}
        if (provides == null) {provides = Set.of();}
        provides = Set.copyOf(provides);
        if (requires == null) {requires = List.of();}
        requires = List.copyOf(requires);
        if (satisfiedWhen == null) {satisfiedWhen = List.of();}
        satisfiedWhen = List.copyOf(satisfiedWhen);
        if (achieve == null) {achieve = List.of();}
        achieve = List.copyOf(achieve);
        if (metadata == null) {metadata = Map.of();}
        metadata = Map.copyOf(metadata);
        if (humanGating == null) {humanGating = HumanGating.NONE;}
        if (outputs == null) {outputs = List.of();}
        outputs = List.copyOf(outputs);
        if (rollback == null) {rollback = List.of();}
        rollback = List.copyOf(rollback);
    }

    public boolean hasForEach() {
        return forEach != null && !forEach.isBlank();
    }

    public static Builder builder(String name) {
        return new Builder(name);
    }

    public static final class Builder {
        private final String                name;
        private       String                description   = "";
        private       Set<String>           provides      = Set.of();
        private       List<GoalRequirement> requires      = List.of();
        private       List<ConditionProbe>  satisfiedWhen = List.of();
        private       List<ResolvedStep>    achieve       = List.of();
        private       Map<String, Object>   metadata      = Map.of();
        private       int                   priority;
        private       String                forEach;
        private       HumanGating           humanGating   = HumanGating.NONE;
        private       List<GoalOutput>      outputs       = List.of();
        private       List<ResolvedStep>    rollback      = List.of();

        private Builder(String name) {
            this.name = name;
        }

        public Builder description(String description)                   {
                                                                             this.description = description;
                                                                             return this;
                                                                         }

        public Builder provides(Set<String> provides)                    {
                                                                             this.provides = provides;
                                                                             return this;
                                                                         }

        public Builder requires(List<GoalRequirement> requires)          {
                                                                             this.requires = requires;
                                                                             return this;
                                                                         }

        public Builder satisfiedWhen(List<ConditionProbe> satisfiedWhen) {
                                                                             this.satisfiedWhen = satisfiedWhen;
                                                                             return this;
                                                                         }

        public Builder achieve(List<ResolvedStep> achieve)               {
                                                                             this.achieve = achieve;
                                                                             return this;
                                                                         }

        public Builder metadata(Map<String, Object> metadata)            {
                                                                             this.metadata = metadata;
                                                                             return this;
                                                                         }

        public Builder priority(int priority)                            {
                                                                             this.priority = priority;
                                                                             return this;
                                                                         }

        public Builder forEach(String forEach)                           {
                                                                             this.forEach = forEach;
                                                                             return this;
                                                                         }

        public Builder humanGating(HumanGating humanGating)              {
                                                                             this.humanGating = humanGating;
                                                                             return this;
                                                                         }

        public Builder outputs(List<GoalOutput> outputs)                 {
                                                                             this.outputs = outputs;
                                                                             return this;
                                                                         }

        public Builder rollback(List<ResolvedStep> rollback)             {
                                                                             this.rollback = rollback;
                                                                             return this;
                                                                         }

        public GoalDefinition build() {
            return new GoalDefinition(name, description, provides, requires,
                                      satisfiedWhen, achieve, metadata, priority, forEach, humanGating, outputs, rollback);
        }
    }
}
