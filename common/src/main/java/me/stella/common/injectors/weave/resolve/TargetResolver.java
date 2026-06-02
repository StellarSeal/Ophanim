package me.stella.common.injectors.weave.resolve;

import me.stella.common.injectors.weave.model.PatchDefinition;

import java.lang.instrument.Instrumentation;

public interface TargetResolver {
    ResolutionResult resolve(PatchDefinition patch, Instrumentation instrumentation, ClassLoaderScope scope);
}
