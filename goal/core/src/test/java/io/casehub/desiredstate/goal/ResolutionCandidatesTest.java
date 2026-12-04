package io.casehub.desiredstate.goal;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class ResolutionCandidatesTest {

    private InMemoryGoalRegistry registry;

    @BeforeEach
    void setUp() {
        registry = new InMemoryGoalRegistry();
    }

    @Nested
    class MultipleProviders {

        @Test
        void returnsAllProvidersForCapability() {
            registry.register(GoalDefinition.builder("manual-entry")
                    .provides(Set.of("phone-number"))
                    .priority(10)
                    .build());
            registry.register(GoalDefinition.builder("provider-lookup")
                    .provides(Set.of("phone-number"))
                    .priority(5)
                    .build());

            GoalStateEvaluator alwaysFalse = goal -> false;
            List<ResolutionCandidate> candidates = registry.resolutionCandidates("phone-number", alwaysFalse);

            assertThat(candidates).hasSize(2);
            assertThat(candidates).extracting(c -> c.goal().name())
                    .containsExactly("manual-entry", "provider-lookup");
        }

        @Test
        void preservesPriorityOrdering() {
            registry.register(GoalDefinition.builder("low")
                    .provides(Set.of("storage"))
                    .priority(1)
                    .build());
            registry.register(GoalDefinition.builder("high")
                    .provides(Set.of("storage"))
                    .priority(100)
                    .build());
            registry.register(GoalDefinition.builder("mid")
                    .provides(Set.of("storage"))
                    .priority(50)
                    .build());

            List<ResolutionCandidate> candidates = registry.resolutionCandidates("storage", g -> true);

            assertThat(candidates).extracting(c -> c.goal().name())
                    .containsExactly("high", "mid", "low");
        }
    }

    @Nested
    class AvailabilityEvaluation {

        @Test
        void availableWhenNoRequirements() {
            registry.register(GoalDefinition.builder("simple")
                    .provides(Set.of("thing"))
                    .build());

            List<ResolutionCandidate> candidates = registry.resolutionCandidates("thing", g -> false);

            assertThat(candidates).hasSize(1);
            assertThat(candidates.getFirst().available()).isTrue();
            assertThat(candidates.getFirst().unmetRequires()).isEmpty();
        }

        @Test
        void availableWhenNamedRequirementSatisfied() {
            registry.register(GoalDefinition.builder("prereq")
                    .provides(Set.of("base"))
                    .build());
            registry.register(GoalDefinition.builder("dependent")
                    .provides(Set.of("feature"))
                    .requires(List.of(GoalRequirement.named("prereq")))
                    .build());

            GoalStateEvaluator satisfied = goal -> goal.name().equals("prereq");
            List<ResolutionCandidate> candidates = registry.resolutionCandidates("feature", satisfied);

            assertThat(candidates).hasSize(1);
            assertThat(candidates.getFirst().available()).isTrue();
            assertThat(candidates.getFirst().unmetRequires()).isEmpty();
        }

        @Test
        void unavailableWhenNamedRequirementNotSatisfied() {
            registry.register(GoalDefinition.builder("prereq")
                    .provides(Set.of("base"))
                    .build());
            registry.register(GoalDefinition.builder("dependent")
                    .provides(Set.of("feature"))
                    .requires(List.of(GoalRequirement.named("prereq")))
                    .build());

            List<ResolutionCandidate> candidates = registry.resolutionCandidates("feature", g -> false);

            assertThat(candidates).hasSize(1);
            assertThat(candidates.getFirst().available()).isFalse();
            assertThat(candidates.getFirst().unmetRequires()).containsExactly("prereq");
        }

        @Test
        void unavailableWhenNamedRequirementNotRegistered() {
            registry.register(GoalDefinition.builder("dependent")
                    .provides(Set.of("feature"))
                    .requires(List.of(GoalRequirement.named("missing")))
                    .build());

            List<ResolutionCandidate> candidates = registry.resolutionCandidates("feature", g -> true);

            assertThat(candidates).hasSize(1);
            assertThat(candidates.getFirst().available()).isFalse();
            assertThat(candidates.getFirst().unmetRequires()).containsExactly("missing");
        }

        @Test
        void availableWhenCapabilityRequirementHasSatisfiedProvider() {
            registry.register(GoalDefinition.builder("sms-provider")
                    .provides(Set.of("sms", "sms/receive"))
                    .build());
            registry.register(GoalDefinition.builder("phone-from-provider")
                    .provides(Set.of("phone-number"))
                    .requires(List.of(GoalRequirement.capability("sms", "receive")))
                    .build());

            GoalStateEvaluator smsAvailable = goal -> goal.name().equals("sms-provider");
            List<ResolutionCandidate> candidates = registry.resolutionCandidates("phone-number", smsAvailable);

            assertThat(candidates).hasSize(1);
            assertThat(candidates.getFirst().available()).isTrue();
        }

        @Test
        void unavailableWhenCapabilityRequirementHasNoSatisfiedProvider() {
            registry.register(GoalDefinition.builder("sms-provider")
                    .provides(Set.of("sms", "sms/receive"))
                    .build());
            registry.register(GoalDefinition.builder("phone-from-provider")
                    .provides(Set.of("phone-number"))
                    .requires(List.of(GoalRequirement.capability("sms", "receive")))
                    .build());

            List<ResolutionCandidate> candidates = registry.resolutionCandidates("phone-number", g -> false);

            assertThat(candidates).hasSize(1);
            assertThat(candidates.getFirst().available()).isFalse();
            assertThat(candidates.getFirst().unmetRequires()).containsExactly("sms/receive");
        }

        @Test
        void tracksMultipleUnmetRequirements() {
            registry.register(GoalDefinition.builder("complex")
                    .provides(Set.of("output"))
                    .requires(List.of(
                            GoalRequirement.named("dep-a"),
                            GoalRequirement.named("dep-b"),
                            GoalRequirement.capability("service")))
                    .build());

            List<ResolutionCandidate> candidates = registry.resolutionCandidates("output", g -> false);

            assertThat(candidates).hasSize(1);
            assertThat(candidates.getFirst().available()).isFalse();
            assertThat(candidates.getFirst().unmetRequires())
                    .containsExactly("dep-a", "dep-b", "service");
        }
    }

    @Nested
    class SubCapabilityFiltering {

        @Test
        void capabilityWithoutSubMatchesAnyProvider() {
            registry.register(GoalDefinition.builder("basic-sms")
                    .provides(Set.of("sms"))
                    .build());
            registry.register(GoalDefinition.builder("needs-sms")
                    .provides(Set.of("comms"))
                    .requires(List.of(GoalRequirement.capability("sms")))
                    .build());

            GoalStateEvaluator smsOk = goal -> goal.name().equals("basic-sms");
            List<ResolutionCandidate> candidates = registry.resolutionCandidates("comms", smsOk);

            assertThat(candidates).hasSize(1);
            assertThat(candidates.getFirst().available()).isTrue();
        }

        @Test
        void subCapabilityFiltersToMatchingProviders() {
            registry.register(GoalDefinition.builder("send-only")
                    .provides(Set.of("sms", "sms/send"))
                    .build());
            registry.register(GoalDefinition.builder("needs-receive")
                    .provides(Set.of("comms"))
                    .requires(List.of(GoalRequirement.capability("sms", "receive")))
                    .build());

            GoalStateEvaluator sendOk = goal -> goal.name().equals("send-only");
            List<ResolutionCandidate> candidates = registry.resolutionCandidates("comms", sendOk);

            assertThat(candidates).hasSize(1);
            assertThat(candidates.getFirst().available()).isFalse();
            assertThat(candidates.getFirst().unmetRequires()).containsExactly("sms/receive");
        }
    }

    @Nested
    class EmptyProviders {

        @Test
        void returnsEmptyForUnknownCapability() {
            List<ResolutionCandidate> candidates = registry.resolutionCandidates("nonexistent", g -> true);

            assertThat(candidates).isEmpty();
        }
    }

    @Nested
    class SignalSetupScenario {

        @Test
        void signalPhoneNumberResolution() {
            registry.register(GoalDefinition.builder("signal-phone-manual")
                    .description("Enter a phone number manually")
                    .provides(Set.of("signal-number"))
                    .priority(10)
                    .build());

            registry.register(GoalDefinition.builder("sms-provider")
                    .provides(Set.of("sms", "sms/receive"))
                    .build());

            registry.register(GoalDefinition.builder("signal-phone-from-provider")
                    .description("Select from a configured SMS provider")
                    .provides(Set.of("signal-number"))
                    .priority(5)
                    .requires(List.of(GoalRequirement.capability("sms", "receive")))
                    .build());

            GoalStateEvaluator noSmsProvider = goal -> false;
            List<ResolutionCandidate> candidates = registry.resolutionCandidates("signal-number", noSmsProvider);

            assertThat(candidates).hasSize(2);

            ResolutionCandidate manual = candidates.get(0);
            assertThat(manual.goal().name()).isEqualTo("signal-phone-manual");
            assertThat(manual.available()).isTrue();
            assertThat(manual.unmetRequires()).isEmpty();

            ResolutionCandidate fromProvider = candidates.get(1);
            assertThat(fromProvider.goal().name()).isEqualTo("signal-phone-from-provider");
            assertThat(fromProvider.available()).isFalse();
            assertThat(fromProvider.unmetRequires()).containsExactly("sms/receive");
        }

        @Test
        void signalPhoneNumberResolutionWithSmsAvailable() {
            registry.register(GoalDefinition.builder("signal-phone-manual")
                    .provides(Set.of("signal-number"))
                    .priority(10)
                    .build());

            registry.register(GoalDefinition.builder("sms-provider")
                    .provides(Set.of("sms", "sms/receive"))
                    .build());

            registry.register(GoalDefinition.builder("signal-phone-from-provider")
                    .provides(Set.of("signal-number"))
                    .priority(5)
                    .requires(List.of(GoalRequirement.capability("sms", "receive")))
                    .build());

            GoalStateEvaluator smsAvailable = goal -> goal.name().equals("sms-provider");
            List<ResolutionCandidate> candidates = registry.resolutionCandidates("signal-number", smsAvailable);

            assertThat(candidates).hasSize(2);
            assertThat(candidates).allMatch(ResolutionCandidate::available);
        }
    }
}
