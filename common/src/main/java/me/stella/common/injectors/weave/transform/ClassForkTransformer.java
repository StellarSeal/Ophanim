package me.stella.common.injectors.weave.transform;

import me.stella.common.injectors.weave.annotation.ForkStaticAllowed;
import me.stella.common.injectors.weave.annotation.OverwriteForkMember;
import me.stella.common.injectors.weave.model.PatchDefinition;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.commons.MethodRemapper;
import org.objectweb.asm.commons.Remapper;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodNode;

import java.io.IOException;
import java.io.InputStream;

public final class ClassForkTransformer {

    public boolean apply(PatchDefinition patch, ClassNode target, TransformDiagnostics diagnostics) throws TransformFailure {
        if (WeaveMarkers.hasMarker(target, patch.id())) {
            diagnostics.add(patch.id(), "class fork already marked on " + target.name);
            return false;
        }

        ClassNode patchNode = readPatchNode(patch.patchClass());
        boolean changed = false;

        for (FieldNode field : patchNode.fields) {
            if (copyField(patch, patchNode, target, field, diagnostics)) {
                changed = true;
            }
        }

        for (MethodNode method : patchNode.methods) {
            if (copyMethod(patch, patchNode, target, method, diagnostics)) {
                changed = true;
            }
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
