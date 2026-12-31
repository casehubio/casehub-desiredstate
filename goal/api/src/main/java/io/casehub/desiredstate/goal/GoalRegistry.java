package io.casehub.desiredstate.goal;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface GoalRegistry {
    void register(GoalDefinition goal);

    Optional<GoalDefinition> resolve(String name);

    List<GoalDefinition> findByCapability(String capability);

    Collection<GoalDefinition> all();

    default List<ResolutionCandidate> resolutionCandidates(String capability, GoalStateEvaluator state) {
        List<GoalDefinition> providers = findByCapability(capability);
        return providers.stream()
                        .map(goal -> evaluateCandidate(goal, state))
                        .toList();
    }

    private ResolutionCandidate evaluateCandidate(GoalDefinition goal, GoalStateEvaluator state) {
        List<String> unmet = new ArrayList<>();
        for (GoalRequirement req : goal.requires()) {
            boolean met = switch (req) {
                case GoalRequirement.Named named -> {
                    Optional<GoalDefinition> resolved = resolve(named.goalName());
                    yield resolved.isPresent() && state.isSatisfied(resolved.get());
                }
                case GoalRequirement.Capability cap -> {
                    List<GoalDefinition> capProviders = findByCapability(cap.name());
                    if (cap.sub() != null) {
                        capProviders = capProviders.stream()
                                                   .filter(g -> g.provides().contains(cap.name() + "/" + cap.sub()))
                                                   .toList();
                    }
                    yield capProviders.stream().anyMatch(state::isSatisfied);
                }
                case GoalRequirement.Resource ignored -> true;
            };
            if (!met) {
                unmet.add(switch (req) {
                    case GoalRequirement.Named named -> named.goalName();
                    case GoalRequirement.Capability cap -> cap.sub() != null ? cap.name() + "/" + cap.sub() : cap.name();
                    case GoalRequirement.Resource res -> res.resourceType();
                });
            }
        }
        return new ResolutionCandidate(goal, unmet.isEmpty(), unmet);
    }
}
