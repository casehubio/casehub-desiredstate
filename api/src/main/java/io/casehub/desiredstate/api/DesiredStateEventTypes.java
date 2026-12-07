package io.casehub.desiredstate.api;

public final class DesiredStateEventTypes {
    private DesiredStateEventTypes() {}

    public static final String RECONCILIATION_COMPLETED =
        "io.casehub.desiredstate.reconciliation.completed";
    public static final String NODE_FAULTED =
        "io.casehub.desiredstate.node.faulted";
    public static final String NODE_DRIFTED =
        "io.casehub.desiredstate.node.drifted";
    public static final String NODE_DRIFT_EXEMPTED = "io.casehub.desiredstate.node.drift.exempted";

    public static final String NODE_RECOVERED =
        "io.casehub.desiredstate.node.recovered";
    public static final String NODE_ALREADY_CONVERGED =
            "io.casehub.desiredstate.node.already-converged";


    public static final String NODE_SUSPENDED =
            "io.casehub.desiredstate.node.suspended";
    public static final String NODE_RESUMED   =
            "io.casehub.desiredstate.node.resumed";
    public static final String LIFECYCLE_STATE_ENTERED =
            "io.casehub.desiredstate.lifecycle.state-entered";
    public static final String LIFECYCLE_STATE_EXITED =
            "io.casehub.desiredstate.lifecycle.state-exited";


    public static final String PLAN_AWAITING_APPROVAL =
            "io.casehub.desiredstate.plan.awaiting-approval";
    public static final String PLAN_APPROVED          =
            "io.casehub.desiredstate.plan.approved";
    public static final String PLAN_REJECTED          =
            "io.casehub.desiredstate.plan.rejected";
    public static final String PLAN_INVALIDATED       =
            "io.casehub.desiredstate.plan.invalidated";
    public static final String ROLLBACK_INITIATED     =
            "io.casehub.desiredstate.rollback.initiated";
    public static final String NODE_ROLLBACK_INITIATED =
            "io.casehub.desiredstate.node.rollback.initiated";
    public static final String ROLLBACK_STEP_SUCCEEDED =
            "io.casehub.desiredstate.rollback.step.succeeded";
    public static final String ROLLBACK_STEP_FAILED =
            "io.casehub.desiredstate.rollback.step.failed";
    public static final String ROLLBACK_MANUALLY_RESOLVED =
            "io.casehub.desiredstate.rollback.manually-resolved";


    public static final String CASCADE_TRIGGERED         =
            "io.casehub.desiredstate.composition.cascade-triggered";
    public static final String CASCADE_COMPLETED         =
            "io.casehub.desiredstate.composition.cascade-completed";
    public static final String CASCADE_DOMAIN_RECOMPILED =
            "io.casehub.desiredstate.composition.cascade-domain-recompiled";
}
