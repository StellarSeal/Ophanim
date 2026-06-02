package me.stella.common.injectors.weave.match;

import me.stella.common.injectors.weave.model.DeclarationSelector;
import me.stella.common.injectors.weave.model.StatementSelector;
import me.stella.common.injectors.weave.transform.TransformFailure;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.LocalVariableNode;
import org.objectweb.asm.tree.MethodNode;

import java.util.ArrayList;
import java.util.List;

public final class DeclarationStatementMatcher implements StatementMatcher {

    @Override
    public List<AbstractInsnNode> find(ClassNode owner, MethodNode method, StatementSelector selector) throws TransformFailure {
        DeclarationSelector declaration = selector.declaration();
        if (method.localVariables == null || method.localVariables.isEmpty()) {
            throw new TransformFailure("Declaration selector requires debug local variable metadata for "
                    + owner.name + "." + method.name + method.desc
                    + "; use an exact opcode selector when LVT is unavailable");
        }

        List<AbstractInsnNode> matches = new ArrayList<>();
        int ordinal = 0;
        for (LocalVariableNode local : method.localVariables) {
            boolean descriptorMatches = declaration.descriptor().equals(local.desc);
            boolean nameMatches = declaration.debugName().isBlank() || declaration.debugName().equals(local.name);
            if (descriptorMatches && nameMatches) {
                if (declaration.localOrdinal() < 0 || declaration.localOrdinal() == ordinal) {
                    matches.add(local.start);
                }
                ordinal++;
            }
        }
        if (matches.size() > 1 && declaration.localOrdinal() < 0) {
            throw new TransformFailure("Declaration selector matched multiple locals of descriptor "
                    + declaration.descriptor() + " in " + owner.name + "." + method.name + method.desc
                    + "; specify localOrdinal");
        }
        return matches;
    }
}
