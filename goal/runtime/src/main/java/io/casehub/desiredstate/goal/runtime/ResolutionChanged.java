package io.casehub.desiredstate.goal.runtime;

import io.casehub.desiredstate.goal.Resolution;

public record ResolutionChanged(String goalName,
                                 Resolution oldResolution,
                                 Resolution newResolution) {}
