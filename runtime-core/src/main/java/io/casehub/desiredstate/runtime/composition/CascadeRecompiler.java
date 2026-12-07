package io.casehub.desiredstate.runtime.composition;

import io.casehub.desiredstate.api.CompilationResult;
import io.casehub.desiredstate.api.DesiredStateGraphFactory;

import java.util.Optional;

@FunctionalInterface
public interface CascadeRecompiler {
    Optional<CompilationResult> recompile(
        CascadeContext context, DesiredStateGraphFactory factory);
}
