package me.stella.common.injectors.weave.resolve;

import me.stella.common.injectors.weave.model.PatchDefinition;

import java.lang.instrument.Instrumentation;

public final class ExactTargetResolver implements TargetResolver {

    @Override
    public ResolutionResult resolve(PatchDefinition patch, Instrumentation instrumentation, ClassLoaderScope scope) {
        ResolutionDiagnostics diagnostics = new ResolutionDiagnostics();
        String target = patch.target().internalName();
        if (instrumentation != null) {
            for (Class<?> loaded : instrumentation.getAllLoadedClasses()) {
                if (loaded.getName().replace('.', '/').equals(target)) {
                    diagnostics.add("exact loaded class match: " + loaded.getName());
                    return ResolutionResult.single(new ResolvedTarget(
                            loaded.getClassLoader(),
                            target,
                            "exact loaded class match",
                            100,
                            ResolutionKind.EXACT
                    ), diagnostics);
                }
            }
        }

        try {
            Class<?> loaded = scope.loadClass(target);
            diagnostics.add("exact class loadable in scope: " + loaded.getName());
            return ResolutionResult.single(new ResolvedTarget(
                    loaded.getClassLoader(),
                    target,
                    "exact class loadable in scope",
                    90,
                    ResolutionKind.EXACT
            ), diagnostics);
        } catch (ClassNotFoundException exception) {
            return ResolutionResult.unresolved("exact target is not currently loadable: " + target);
        }
    }
}
