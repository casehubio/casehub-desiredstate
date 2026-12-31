package io.casehub.desiredstate.goal;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GoalRequirementTest {

    @Test
    void namedRequirementHoldsGoalName() {
        var req = GoalRequirement.named("install-db");

        assertThat(req).isInstanceOf(GoalRequirement.Named.class);
        assertThat(((GoalRequirement.Named) req).goalName()).isEqualTo("install-db");
    }

    @Test
    void namedRequirementRejectsNull() {
        assertThatThrownBy(() -> GoalRequirement.named(null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void capabilityRequirementHoldsName() {
        var req = GoalRequirement.capability("database");

        assertThat(req).isInstanceOf(GoalRequirement.Capability.class);
        var cap = (GoalRequirement.Capability) req;
        assertThat(cap.name()).isEqualTo("database");
        assertThat(cap.sub()).isNull();
    }

    @Test
    void capabilityRequirementWithSub() {
        var req = GoalRequirement.capability("database", "postgresql");

        var cap = (GoalRequirement.Capability) req;
        assertThat(cap.name()).isEqualTo("database");
        assertThat(cap.sub()).isEqualTo("postgresql");
    }

    @Test
    void capabilityRequirementRejectsNullName() {
        assertThatThrownBy(() -> GoalRequirement.capability(null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void capabilityWithNullSubIsValid() {
        var req = GoalRequirement.capability("database", null);

        assertThat(((GoalRequirement.Capability) req).sub()).isNull();
    }

    @Test
    void resourceRequirementHoldsResourceType() {
        var req = GoalRequirement.resource("phone-number");

        assertThat(req).isInstanceOf(GoalRequirement.Resource.class);
        var res = (GoalRequirement.Resource) req;
        assertThat(res.resourceType()).isEqualTo("phone-number");
        assertThat(res.consumes()).isEmpty();
    }

    @Test
    void resourceRequirementRejectsNull() {
        assertThatThrownBy(() -> GoalRequirement.resource(null))
                .isInstanceOf(NullPointerException.class);
    }

}
