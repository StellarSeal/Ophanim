package me.stella.common.injectors.weave.transform;

import me.stella.common.injectors.weave.model.PatchDefinition;
import me.stella.common.injectors.weave.resolve.PlatformTargetRecognizer;
import me.stella.common.injectors.weave.resolve.StructuralTargetMatcher;
import me.stella.common.injectors.weave.runtime.TransformedClassRegistry;
import me.stella.common.injectors.weave.runtime.WeaveRuntimeFlags;
import me.stella.common.injectors.weave.verify.BytecodeVerifier;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;

import java.util.Collection;
import java.util.List;

public final class OphanimWeaveEngine {

    private final List<PatchDefinition> patches;
    private final StructuralTargetMatcher structuralMatcher;
    private final TransformedClassRegistry registry;
    private final ClassForkTransformer classForkTransformer = new ClassForkTransformer();
    private final FunctionInjectionTransformer functionInjectionTransformer = new FunctionInjectionTransformer();
    private final BytecodeVerifier bytecodeVerifier = new BytecodeVerifier();

    public OphanimWeaveEngine(
            Collection<PatchDefinition> patches,
            List<PlatformTargetRecognizer> recognizers,
            TransformedClassRegistry registry
    ) {
        this.patches = List.copyOf(patches);
        this.structuralMatcher = new StructuralTargetMatcher(recognizers);
        this.registry = registry;
    }

    public TransformResult transform(ClassLoader loader, String internalName, byte[] classBytes) throws TransformFailure {
        if (classBytes == null || classBytes.length == 0) {
            return TransformResult.unchanged(new TransformDiagnostics());
        }

        ClassReader reader = new ClassReader(classBytes);
        ClassNode node = new ClassNode(Opcodes.ASM9);
        reader.accept(node, ClassReader.EXPAND_FRAMES);

        TransformDiagnostics diagnostics = new TransformDiagnostics();
        boolean changed = false;
        for (PatchDefinition patch : patches) {
            if (!shouldApply(patch, node)) {
                continue;
            }

            try {
                boolean patchChanged = patch.isClassFork()
                        ? classForkTransformer.apply(patch, node, diagnostics)
                        : functionInjectionTransformer.apply(patch, node, diagnostics);
                if (patchChanged) {
                    registry.markIfAbsent(loader, node.name, patch.id());
                    changed = true;
                }
            } catch (TransformFailure failure) {
                diagnostics.add(patch.id(), failure.getMessage());
                if (patch.required() || WeaveRuntimeFlags.strictMode()) {
                    throw failure;
                }
            }
        }

        if (!changed) {
            return TransformResult.unchanged(diagnostics);
        }

        OphanimClassWriter writer = new OphanimClassWriter(
                reader,
                ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS,
                loader
        );
        node.accept(writer);
        byte[] transformed = writer.toByteArray();
        bytecodeVerifier.verifyReadable(transformed);
        return new TransformResult(transformed, true, diagnostics);
    }

    public boolean mayTransformLoadedClass(Class<?> loaded) {
        String internalName = loaded.getName().replace('.', '/');
        for (PatchDefinition patch : patches) {
            if (patch.target().internalName().equals(internalName)) {
                return true;
            }
        }

        try {
            ClassNode node = structuralMatcher.readClassNode(loaded);
            for (PatchDefinition patch : patches) {
                if (patch.target().smart() && shouldApply(patch, node)) {
                    return true;
                }
            }
        } catch (Exception ignored) {
            return false;
        }
        return false;
    }

    private boolean shouldApply(PatchDefinition patch, ClassNode node) {
        if (node.name.equals(patch.target().internalName())) {
            if (patch.isFunctionInjection()
                    && patch.target().smart()
                    && (node.access & (Opcodes.ACC_INTERFACE | Opcodes.ACC_ABSTRACT)) != 0) {
                return false;
            }
            return true;
        }
        return patch.target().smart() && patch.isFunctionInjection() && structuralMatcher.matches(patch, node);
    }
}
