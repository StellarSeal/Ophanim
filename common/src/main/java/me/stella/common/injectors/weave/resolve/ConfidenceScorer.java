package me.stella.common.injectors.weave.resolve;

import me.stella.common.injectors.weave.annotation.values.StatementKind;
import me.stella.common.injectors.weave.model.FunctionInjectionDefinition;
import me.stella.common.injectors.weave.model.InvocationSelector;
import me.stella.common.injectors.weave.model.PatchDefinition;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.util.List;

public final class ConfidenceScorer {

    public int score(PatchDefinition patch, ClassNode candidate, List<PlatformTargetRecognizer> recognizers) {
        int score = 0;
        if (candidate.name.equals(patch.target().internalName())) {
            score += 50;
        }
        if (candidate.interfaces != null && candidate.interfaces.contains(patch.target().internalName())) {
            score += 40;
        }
        if (patch.isFunctionInjection() && containsTargetMethod(candidate, patch.functionInjection())) {
            score += 35;
        }
        if (patch.isFunctionInjection() && containsRequestedInvocation(candidate, patch.functionInjection())) {
            score += 35;
        }
        if (candidate.name.endsWith("SimplePluginManager")) {
            score += 20;
        }
        if (candidate.name.startsWith("org/bukkit/") || candidate.name.startsWith("io/papermc/")) {
            score += 15;
        }
        for (PlatformTargetRecognizer recognizer : recognizers) {
            score += recognizer.confidence(patch, candidate);
        }
        return score;
    }

    private boolean containsTargetMethod(ClassNode candidate, FunctionInjectionDefinition injection) {
        for (MethodNode method : candidate.methods) {
            if (injection.method().matches(method.name, method.desc)) {
                return true;
            }
        }
        return false;
    }

    private boolean containsRequestedInvocation(ClassNode candidate, FunctionInjectionDefinition injection) {
        if (injection.statement().kind() != StatementKind.INVOCATION) {
            return false;
        }
        InvocationSelector selector = injection.statement().invocation();
        for (MethodNode method : candidate.methods) {
            if (!injection.method().matches(method.name, method.desc)) {
                continue;
            }
            for (AbstractInsnNode instruction = method.instructions.getFirst();
                 instruction != null;
                 instruction = instruction.getNext()) {
                if (instruction instanceof MethodInsnNode methodInsn
                        && selector.ownerInternalName().equals(methodInsn.owner)
                        && selector.name().equals(methodInsn.name)
                        && selector.descriptor().equals(methodInsn.desc)) {
                    return true;
                }
            }
        }
        return false;
    }
}
