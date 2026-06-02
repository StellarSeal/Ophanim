package me.stella.common.injectors.weave.resolve;

import java.util.List;

public record ResolutionResult(List<ResolvedTarget> targets, ResolutionDiagnostics diagnostics) {

    public ResolutionResult {
        targets = List.copyOf(targets);
    }

    public boolean resolved() {
        return !targets.isEmpty();
    }

    public static ResolutionResult unresolved(String reason) {
        ResolutionDiagnostics diagnostics = new ResolutionDiagnostics();
        diagnostics.add(reason);
        return new ResolutionResult(List.of(), diagnostics);
    }

    public static ResolutionResult single(ResolvedTarget target, ResolutionDiagnostics diagnostics) {
        return new ResolutionResult(List.of(target), diagnostics);
    }
}
