package me.stella.common.injectors.weave.match;

import me.stella.common.injectors.weave.model.OpcodeSelector;
import me.stella.common.injectors.weave.model.StatementSelector;
import me.stella.common.injectors.weave.transform.TransformFailure;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;

import java.util.ArrayList;
import java.util.List;

public final class OpcodeStatementMatcher implements StatementMatcher {

    @Override
    public List<AbstractInsnNode> find(ClassNode owner, MethodNode method, StatementSelector selector) throws TransformFailure {
        OpcodeSelector opcodeSelector = selector.opcode();
        int[] opcodes = opcodes(opcodeSelector);
        List<AbstractInsnNode> allMatches = new ArrayList<>();

        for (AbstractInsnNode instruction = method.instructions.getFirst();
             instruction != null;
             instruction = instruction.getNext()) {
            int opcode = instruction.getOpcode();
            for (int candidate : opcodes) {
                if (opcode == candidate) {
                    allMatches.add(instruction);
                    break;
                }
            }
        }

        if (opcodeSelector.ordinal() >= 0 && allMatches.size() > opcodeSelector.ordinal()) {
            return List.of(allMatches.get(opcodeSelector.ordinal()));
        }
        return allMatches;
    }

    private int[] opcodes(OpcodeSelector selector) throws TransformFailure {
        if (selector.opcode() >= 0) {
            return new int[]{selector.opcode()};
        }

        String keyword = selector.keyword().trim().toLowerCase();
        return switch (keyword) {
            case "return" -> new int[]{
                    Opcodes.RETURN,
                    Opcodes.IRETURN,
                    Opcodes.LRETURN,
                    Opcodes.FRETURN,
                    Opcodes.DRETURN,
                    Opcodes.ARETURN
            };
            case "throw" -> new int[]{Opcodes.ATHROW};
            case "break", "continue" -> throw new TransformFailure(
                    "Unsupported symbolic opcode selector: " + keyword
                            + " requires control-flow graph recognition. Use exact opcode GOTO with ordinal.");
            case "" -> throw new TransformFailure("Opcode selector requires keyword or exact opcode");
            default -> throw new TransformFailure("Unsupported opcode keyword selector: " + selector.keyword());
        };
    }
}
