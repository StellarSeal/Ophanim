package me.stella.common.injectors.weave.resolve;

import me.stella.common.injectors.weave.model.PatchDefinition;
import org.objectweb.asm.tree.ClassNode;

import java.lang.instrument.Instrumentation;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public final class SmartTargetResolver implements TargetResolver {

    private static final int SAFE_MARGIN = 20;

    private final CandidateClassFilter candidateFilter = new CandidateClassFilter();
    private final StructuralTargetMatcher structuralMatcher;

    public SmartTargetResolver(List<PlatformTargetRecognizer> recognizers) {
        this.structuralMatcher = new StructuralTargetMatcher(recognizers);
    }

    @Override
    public ResolutionResult resolve(PatchDefinition patch, Instrumentation instrumentation, ClassLoaderScope scope) {
        if (!patch.target().smart() || instrumentation == null) {
            return new ExactTargetResolver().resolve(patch, instrumentation, scope);
        }

        ResolutionDiagnostics diagnostics = new ResolutionDiagnostics();
        List<ResolvedTarget> candidates = new ArrayList<>();
        for (Class<?> loaded : instrumentation.getAllLoadedClasses()) {
            if (!candidateFilter.accept(loaded)) {
                continue;
            }
            try {
                ClassNode node = structuralMatcher.readClassNode(loaded);
                int score = structuralMatcher.score(patch, node);
                if (score >= StructuralTargetMatcher.DEFAULT_THRESHOLD) {
                    candidates.add(new ResolvedTarget(
                            loaded.getClassLoader(),
                            node.name,
                            "smart structural score " + score,
                            score,
                            ResolutionKind.STRUCTURAL_MATCH
                    ));
                    diagnostics.add(node.name + " score=" + score);
                }
            } catch (Exception exception) {
                diagnostics.add("skipped " + loaded.getName() + ": " + exception.getMessage());
            }
        }

        candidates.sort(Comparator.comparingInt(ResolvedTarget::confidence).reversed());
        if (candidates.isEmpty()) {
            diagnostics.add("no smart target matched " + patch.id());
            return new ResolutionResult(List.of(), diagnostics);
        }
        if (candidates.size() > 1
                && candidates.get(0).confidence() - candidates.get(1).confidence() < SAFE_MARGIN) {
            diagnostics.add("ambiguous smart target for " + patch.id());
            return new ResolutionResult(List.of(), diagnostics);
        }
        return ResolutionResult.single(candidates.get(0), diagnostics);
    }
}
