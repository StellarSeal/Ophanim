package me.stella.common.injectors.weave.resolve;

import me.stella.common.injectors.weave.model.PatchDefinition;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

public final class StructuralTargetMatcher {

    public static final int DEFAULT_THRESHOLD = 100;

    private final CandidateClassFilter candidateFilter = new CandidateClassFilter();
    private final ConfidenceScorer confidenceScorer = new ConfidenceScorer();
    private final List<PlatformTargetRecognizer> recognizers;
    private final int threshold;

    public StructuralTargetMatcher(List<PlatformTargetRecognizer> recognizers) {
        this(recognizers, DEFAULT_THRESHOLD);
    }

    public StructuralTargetMatcher(List<PlatformTargetRecognizer> recognizers, int threshold) {
        this.recognizers = List.copyOf(recognizers);
        this.threshold = threshold;
    }

    public boolean matches(PatchDefinition patch, ClassNode candidate) {
        if (!candidateFilter.accept(candidate)) {
            return false;
        }
        return score(patch, candidate) >= threshold;
    }

    public int score(PatchDefinition patch, ClassNode candidate) {
        return confidenceScorer.score(patch, candidate, recognizers);
    }

    public ClassNode readClassNode(Class<?> candidate) throws IOException {
        String resourceName = candidate.getName().replace('.', '/') + ".class";
        ClassLoader loader = candidate.getClassLoader();
        InputStream input = loader == null
                ? ClassLoader.getSystemResourceAsStream(resourceName)
                : loader.getResourceAsStream(resourceName);
        if (input == null) {
            throw new IOException("class bytes unavailable for " + candidate.getName());
        }
        try (input) {
            ClassReader reader = new ClassReader(input);
            ClassNode node = new ClassNode(Opcodes.ASM9);
            reader.accept(node, ClassReader.EXPAND_FRAMES);
            return node;
        }
    }
}
