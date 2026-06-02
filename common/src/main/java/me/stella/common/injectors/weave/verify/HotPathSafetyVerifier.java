package me.stella.common.injectors.weave.verify;

import me.stella.common.injectors.weave.model.PatchDefinition;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

public final class HotPathSafetyVerifier {

    public void verify(PatchDefinition patch, List<String> errors) {
        if (!patch.isFunctionInjection()) {
            return;
        }

        try {
            ClassNode node = readPatchNode(patch.patchClass());
            for (MethodNode method : node.methods) {
                if (!"before".equals(method.name) && !"after".equals(method.name)) {
                    continue;
                }
                for (AbstractInsnNode instruction = method.instructions.getFirst();
                     instruction != null;
                     instruction = instruction.getNext()) {
                    if (instruction.getOpcode() == Opcodes.NEW) {
                        TypeInsnNode type = (TypeInsnNode) instruction;
                        errors.add("Hot-path hook allocates object in " + patch.id() + ": new " + type.desc);
                    }
                    if (instruction instanceof MethodInsnNode methodInsn
                            && (methodInsn.owner.startsWith("java/lang/reflect/")
                            || methodInsn.owner.equals("java/lang/Class")
                            || methodInsn.owner.startsWith("java/lang/invoke/"))) {
                        errors.add("Hot-path hook references reflection/invoke API in "
                                + patch.id() + ": " + methodInsn.owner + "." + methodInsn.name);
                    }
                }
            }
        } catch (IOException exception) {
            errors.add("Unable to verify hot-path patch bytes for " + patch.id() + ": " + exception.getMessage());
        }
    }

    private ClassNode readPatchNode(Class<?> patchClass) throws IOException {
        String resource = patchClass.getSimpleName() + ".class";
        try (InputStream input = patchClass.getResourceAsStream(resource)) {
            if (input == null) {
                throw new IOException("missing patch class resource");
            }
            ClassReader reader = new ClassReader(input);
            ClassNode node = new ClassNode(Opcodes.ASM9);
            reader.accept(node, ClassReader.EXPAND_FRAMES);
            return node;
        }
    }
}
