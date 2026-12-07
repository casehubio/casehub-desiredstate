package io.casehub.desiredstate.persistence.jpa;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

@Entity
@Table(name = "ds_goal_resolution")
public class GoalResolutionEntity {

    @Id
    @Column(name = "goal_name")
    String goalName;

    @Column(name = "selected_goal_name", nullable = false)
    String selectedGoalName;

    @Column(name = "resolved_at", nullable = false)
    Instant resolvedAt;

    @Column(name = "confirmed_by")
    String confirmedBy;

    @Column(name = "output_values", columnDefinition = "TEXT")
    String outputValues;
}
