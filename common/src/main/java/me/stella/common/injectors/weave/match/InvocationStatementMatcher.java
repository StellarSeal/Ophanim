package me.stella.common.injectors.weave.match;

import me.stella.common.injectors.weave.annotation.values.InvokeKind;
import me.stella.common.injectors.weave.model.InvocationSelector;
import me.stella.common.injectors.weave.model.StatementSelector;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.util.ArrayList;
import java.util.List;

public final class InvocationStatementMatcher implements StatementMatcher {

    @Override
    public List<AbstractInsnNode> find(ClassNode owner, MethodNode method, StatementSelector selector) {
        InvocationSelector invocation = selector.invocation();
        List<AbstractInsnNode> matches = new ArrayList<>();
        for (AbstractInsnNode instruction = method.instructions.getFirst();
             instruction != null;
             instruction = instruction.getNext()) {
            if (instruction instanceof MethodInsnNode methodInsn
                    && invocation.ownerInternalName().equals(methodInsn.owner)
                    && invocation.name().equals(methodInsn.name)
                    && invocation.descriptor().equals(methodInsn.desc)
                    && invokeKindMatches(invocation.invokeKind(), methodInsn.getOpcode(), methodInsn.itf)) {
                matches.add(instruction);
            }
        }
        return matches;
    }

    private boolean invokeKindMatches(InvokeKind kind, int opcode, boolean interfaceCall) {
        return switch (kind) {
            case ANY -> true;
            case STATIC -> opcode == Opcodes.INVOKESTATIC;
            case VIRTUAL -> opcode == Opcodes.INVOKEVIRTUAL && !interfaceCall;
            case INTERFACE -> opcode == Opcodes.INVOKEINTERFACE || interfaceCall;
            case SPECIAL -> opcode == Opcodes.INVOKESPECIAL;
        };
    }
}
