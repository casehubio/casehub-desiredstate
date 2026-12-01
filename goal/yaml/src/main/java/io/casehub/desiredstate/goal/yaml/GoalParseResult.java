package io.casehub.desiredstate.goal.yaml;

import io.casehub.desiredstate.goal.GoalDefinition;
import io.casehub.yaml.core.annotation.AnnotationMap;

public record GoalParseResult(GoalDefinition goal, AnnotationMap annotations) {}
