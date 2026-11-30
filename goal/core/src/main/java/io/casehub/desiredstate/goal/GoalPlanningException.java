package io.casehub.desiredstate.goal;

public class GoalPlanningException extends RuntimeException {

    private final String goalName;

    public GoalPlanningException(String goalName, String message) {
        super(message);
        this.goalName = goalName;
    }

    public String goalName() {
        return goalName;
    }
}
