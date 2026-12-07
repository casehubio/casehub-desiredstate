package io.casehub.desiredstate.goal;

public record ResolutionChanged(String goalName,
                                 Resolution oldResolution,
                                 Resolution newResolution) {}
