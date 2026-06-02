package me.stella.common.injectors.weave.transform;

import me.stella.common.injectors.weave.annotation.ForkStaticAllowed;
import me.stella.common.injectors.weave.annotation.OverwriteForkMember;
import me.stella.common.injectors.weave.model.PatchDefinition;
import me.stella.common.injectors.weave.runtime.OphanimProbeRegistry;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.commons.MethodRemapper;
import org.objectweb.asm.commons.Remapper;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.io.IOException;
import java.io.InputStream;
import java.util.Iterator;

public final class ClassForkTransformer {

    private static final String PROBE_ASSIGN_OWNER = Type.getInternalName(OphanimProbeRegistry.class);
    private static final String PROBE_ASSIGN_NAME = "assignProbeId";
    private static final String PROBE_ASSIGN_DESC = "(Ljava/lang/Object;)V";

    public boolean apply(PatchDefinition patch, ClassNode target, TransformDiagnostics diagnostics) throws TransformFailure {
        if (WeaveMarkers.hasMarker(target, patch.id())) {
            diagnostics.add(patch.id(), "class fork already marked on " + target.name);
            return false;
        }

        ClassNode patchNode = readPatchNode(patch.patchClass());
        boolean changed = false;
        boolean hasProbeField = false;

        for (FieldNode field : patchNode.fields) {
            if (copyField(patch, patchNode, target, field, diagnostics)) {
                changed = true;
            }
            if (OphanimProbeRegistry.PROBE_ID_FIELD.equals(field.name) && "I".equals(field.desc)) {
                hasProbeField = true;
            }
        }

        for (MethodNode method : patchNode.methods) {
            if (copyMethod(patch, patchNode, target, method, diagnostics)) {
                changed = true;
            }
        }

        if (hasProbeField && injectProbeAssignment(target, diagnostics, patch.id())) {
            changed = true;
        }

        if (changed) {
            WeaveMarkers.addMarker(target, patch.id());
        }
        return changed;
    }

    private boolean copyField(
            PatchDefinition patch,
            ClassNode patchNode,
            ClassNode target,
            FieldNode field,
            TransformDiagnostics diagnostics
    ) throws TransformFailure {
        boolean isStatic = (field.access & Opcodes.ACC_STATIC) != 0;
        if (isStatic && !AsmAnnotations.hasAnnotation(field.visibleAnnotations, ForkStaticAllowed.class)) {
            throw new TransformFailure("Static field fork is not allowed without @ForkStaticAllowed: "
                    + patch.id() + " " + field.name + field.desc);
        }
        if (field.desc.contains('L' + patchNode.name + ';')) {
            throw new TransformFailure("Fork field descriptor references patch class and cannot be remapped safely: "
                    + patch.id() + " " + field.name + field.desc);
        }

        FieldNode existing = findField(target, field.name);
        if (existing != null) {
            if (!existing.desc.equals(field.desc)) {
                throw new TransformFailure("Field fork conflict on " + target.name + "." + field.name
                        + ": existing " + existing.desc + ", patch " + field.desc);
            }
            diagnostics.add(patch.id(), "field already present: " + target.name + "." + field.name + field.desc);
            return false;
        }

        int copiedAccess = field.access | Opcodes.ACC_SYNTHETIC;
        target.fields.add(new FieldNode(copiedAccess, field.name, field.desc, field.signature, field.value));
        diagnostics.add(patch.id(), "added field " + target.name + "." + field.name + field.desc);
        return true;
    }

    private boolean copyMethod(
            PatchDefinition patch,
            ClassNode patchNode,
            ClassNode target,
            MethodNode method,
            TransformDiagnostics diagnostics
    ) throws TransformFailure {
        if ("<init>".equals(method.name) || "<clinit>".equals(method.name)) {
            return false;
        }

        boolean isStatic = (method.access & Opcodes.ACC_STATIC) != 0;
        if (isStatic && !AsmAnnotations.hasAnnotation(method.visibleAnnotations, ForkStaticAllowed.class)) {
            throw new TransformFailure("Static method fork is not allowed without @ForkStaticAllowed: "
                    + patch.id() + " " + method.name + method.desc);
        }

        MethodNode existing = findMethod(target, method.name, method.desc);
        if (existing != null) {
            if (!AsmAnnotations.hasAnnotation(method.visibleAnnotations, OverwriteForkMember.class)) {
                throw new TransformFailure("Method fork conflict on " + target.name + "." + method.name
                        + method.desc + " from patch " + patch.id());
            }
            target.methods.remove(existing);
            diagnostics.add(patch.id(), "overwrote method " + target.name + "." + method.name + method.desc);
        }

        MethodNode copied = new MethodNode(
                Opcodes.ASM9,
                method.access | Opcodes.ACC_SYNTHETIC,
                method.name,
                method.desc,
                method.signature,
                method.exceptions == null ? null : method.exceptions.toArray(String[]::new)
        );
        Remapper remapper = new Remapper() {
            @Override
            public String map(String internalName) {
                return patchNode.name.equals(internalName) ? target.name : internalName;
            }
        };
        method.accept(new MethodRemapper(copied, remapper));
        target.methods.add(copied);
        diagnostics.add(patch.id(), "added method " + target.name + "." + method.name + method.desc);
        return true;
    }

    private boolean injectProbeAssignment(ClassNode target, TransformDiagnostics diagnostics, String patchId) {
        boolean changed = false;
        for (MethodNode method : target.methods) {
            if (!"<init>".equals(method.name) || hasProbeAssignment(method)) {
                continue;
            }
            for (AbstractInsnNode instruction = method.instructions.getFirst();
                 instruction != null;
                 instruction = instruction.getNext()) {
                if (instruction.getOpcode() == Opcodes.RETURN) {
                    InsnList assignment = new InsnList();
                    assignment.add(new VarInsnNode(Opcodes.ALOAD, 0));
                    assignment.add(new MethodInsnNode(
                            Opcodes.INVOKESTATIC,
                            PROBE_ASSIGN_OWNER,
                            PROBE_ASSIGN_NAME,
                            PROBE_ASSIGN_DESC,
                            false
                    ));
                    method.instructions.insertBefore(instruction, assignment);
                    changed = true;
                }
            }
        }
        if (changed) {
            diagnostics.add(patchId, "added constructor probe id assignment to " + target.name);
        }
        return changed;
    }

    private boolean hasProbeAssignment(MethodNode method) {
        for (AbstractInsnNode instruction = method.instructions.getFirst();
             instruction != null;
             instruction = instruction.getNext()) {
            if (instruction instanceof MethodInsnNode methodInsn
                    && PROBE_ASSIGN_OWNER.equals(methodInsn.owner)
                    && PROBE_ASSIGN_NAME.equals(methodInsn.name)
                    && PROBE_ASSIGN_DESC.equals(methodInsn.desc)) {
                return true;
            }
        }
        return false;
    }

    private FieldNode findField(ClassNode target, String name) {
        for (FieldNode field : target.fields) {
            if (field.name.equals(name)) {
                return field;
            }
        }
        return null;
    }

    private MethodNode findMethod(ClassNode target, String name, String descriptor) {
        for (MethodNode method : target.methods) {
            if (method.name.equals(name) && method.desc.equals(descriptor)) {
                return method;
            }
        }
        return null;
    }

    private ClassNode readPatchNode(Class<?> patchClass) throws TransformFailure {
        String resource = patchClass.getSimpleName() + ".class";
        try (InputStream input = patchClass.getResourceAsStream(resource)) {
            if (input == null) {
                throw new TransformFailure("Unable to locate patch class bytes: " + patchClass.getName());
            }
            ClassReader reader = new ClassReader(input);
            ClassNode node = new ClassNode(Opcodes.ASM9);
            reader.accept(node, ClassReader.EXPAND_FRAMES);
            return node;
        } catch (IOException exception) {
            throw new TransformFailure("Unable to read patch class bytes: " + patchClass.getName(), exception);
        }
    }
}
