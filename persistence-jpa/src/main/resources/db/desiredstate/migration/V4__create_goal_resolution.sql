CREATE TABLE ds_goal_resolution (
    goal_name          VARCHAR(255) NOT NULL,
    selected_goal_name VARCHAR(255) NOT NULL,
    resolved_at        TIMESTAMP NOT NULL,
    confirmed_by       VARCHAR(255),
    PRIMARY KEY (goal_name)
);
