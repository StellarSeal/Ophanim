package me.stella.common.injectors.weave.transform;

import me.stella.common.injectors.weave.match.DeclarationStatementMatcher;
import me.stella.common.injectors.weave.match.InvocationStatementMatcher;
import me.stella.common.injectors.weave.match.OpcodeStatementMatcher;
import me.stella.common.injectors.weave.match.StatementMatcher;
import me.stella.common.injectors.weave.model.CaptureSpec;
import me.stella.common.injectors.weave.model.FunctionInjectionDefinition;
import me.stella.common.injectors.weave.model.HookMethod;
import me.stella.common.injectors.weave.model.PatchDefinition;
import me.stella.common.injectors.weave.model.StatementSelector;
import me.stella.common.injectors.weave.runtime.OphanimBridge;
import me.stella.common.injectors.weave.runtime.OphanimProbeRegistry;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TryCatchBlockNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.util.List;

public final class FunctionInjectionTransformer {

    private static final String BUKKIT_LISTENER_TIMING_PATCH =
            "bukkit.simple-plugin-manager.call-event.listener-timing";
    private static final String BUKKIT_LISTENER_TIMING_SEMANTIC_PATCH =
            "bukkit.simple-plugin-manager.call-event.listener-timing-semantic";
    private static final String BUKKIT_REGISTERED_LISTENER = "org/bukkit/plugin/RegisteredListener";
    private static final String BUKKIT_EVENT_DESC = "(Lorg/bukkit/event/Event;)V";
    private static final String BRIDGE_OWNER = Type.getInternalName(OphanimBridge.class);
    private static final String SYSTEM_OWNER = Type.getInternalName(System.class);

    private final StatementMatcher invocationMatcher = new InvocationStatementMatcher();
    private final StatementMatcher declarationMatcher = new DeclarationStatementMatcher();
    private final StatementMatcher opcodeMatcher = new OpcodeStatementMatcher();

    public boolean apply(PatchDefinition patch, ClassNode target, TransformDiagnostics diagnostics) throws TransformFailure {
        if (WeaveMarkers.hasMarker(target, patch.id())) {
            diagnostics.add(patch.id(), "function injection already marked on " + target.name);
            return false;
        }

        FunctionInjectionDefinition injection = patch.functionInjection();
        boolean changed = false;
        for (MethodNode method : target.methods) {
            if (!injection.method().matches(method.name, method.desc)) {
                continue;
            }
            if ((method.access & (Opcodes.ACC_ABSTRACT | Opcodes.ACC_NATIVE)) != 0) {
                throw new TransformFailure("Cannot inject into abstract/native method: "
                        + target.name + "." + method.name + method.desc);
            }

            List<AbstractInsnNode> selected = selectStatements(patch, target, method, injection);
            for (AbstractInsnNode instruction : selected) {
                injectAtInstruction(patch, target, method, instruction, diagnostics);
                changed = true;
            }
        }

        if (changed) {
            WeaveMarkers.addMarker(target, patch.id());
        }
        return changed;
    }

    private List<AbstractInsnNode> selectStatements(
            PatchDefinition patch,
            ClassNode target,
            MethodNode method,
            FunctionInjectionDefinition injection
    ) throws TransformFailure {
        StatementSelector selector = injection.statement();
        StatementMatcher matcher = switch (selector.kind()) {
            case INVOCATION -> invocationMatcher;
            case DECLARATION -> declarationMatcher;
            case OPCODE -> opcodeMatcher;
        };

        List<AbstractInsnNode> matches = matcher.find(target, method, selector);
        if (matches.isEmpty()) {
            throw new TransformFailure("Statement selector matched zero instructions for patch "
                    + patch.id() + " in " + target.name + "." + method.name + method.desc);
        }
        if (injection.requireUnique() && matches.size() > 1) {
            throw new TransformFailure("Statement selector matched " + matches.size()
                    + " instructions for unique patch " + patch.id()
                    + " in " + target.name + "." + method.name + method.desc);
        }
        if (injection.ordinal() >= 0) {
            if (injection.ordinal() >= matches.size()) {
                throw new TransformFailure("Statement selector ordinal " + injection.ordinal()
                        + " is outside " + matches.size() + " matches for patch " + patch.id());
            }
            return List.of(matches.get(injection.ordinal()));
        }
        return matches;
    }

    private void injectAtInstruction(
            PatchDefinition patch,
            ClassNode target,
            MethodNode method,
            AbstractInsnNode instruction,
            TransformDiagnostics diagnostics
    ) throws TransformFailure {
        FunctionInjectionDefinition injection = patch.functionInjection();
        if (instruction instanceof MethodInsnNode methodInsn) {
            if (canUseBukkitListenerTimingSemantic(patch, methodInsn)) {
                injectBukkitListenerTimingSemantic(target, method, methodInsn);
                diagnostics.add(patch.id(), "installed optimized semantic listener timing wrapper in "
                        + target.name + "." + method.name + method.desc);
                return;
            }
            if (canUseBukkitListenerTiming(patch, methodInsn)) {
                injectBukkitListenerTiming(target, method, methodInsn);
                diagnostics.add(patch.id(), "installed optimized legacy listener timing wrapper in "
                        + target.name + "." + method.name + method.desc);
                return;
            }
            injectGenericInvocation(injection, method, methodInsn);
            diagnostics.add(patch.id(), "installed generic invocation wrapper in "
                    + target.name + "." + method.name + method.desc);
            return;
        }

        if (injection.hasAfter()) {
            throw new TransformFailure("After injection is not supported for non-invocation statement kind "
                    + injection.statement().kind());
        }
        injectBeforeOnly(injection, method, instruction);
        diagnostics.add(patch.id(), "installed before-only " + injection.statement().kind() + " injection in "
                + target.name + "." + method.name + method.desc);
    }

    private boolean canUseBukkitListenerTimingSemantic(PatchDefinition patch, MethodInsnNode methodInsn) {
        return BUKKIT_LISTENER_TIMING_SEMANTIC_PATCH.equals(patch.id())
                && BUKKIT_REGISTERED_LISTENER.equals(methodInsn.owner)
                && "callEvent".equals(methodInsn.name)
                && BUKKIT_EVENT_DESC.equals(methodInsn.desc)
                && methodInsn.getOpcode() == Opcodes.INVOKEVIRTUAL;
    }

    private boolean canUseBukkitListenerTiming(PatchDefinition patch, MethodInsnNode methodInsn) {
        return BUKKIT_LISTENER_TIMING_PATCH.equals(patch.id())
                && BUKKIT_REGISTERED_LISTENER.equals(methodInsn.owner)
                && "callEvent".equals(methodInsn.name)
                && BUKKIT_EVENT_DESC.equals(methodInsn.desc)
                && methodInsn.getOpcode() == Opcodes.INVOKEVIRTUAL;
    }

    private void injectBeforeOnly(
            FunctionInjectionDefinition injection,
            MethodNode method,
            AbstractInsnNode instruction
    ) throws TransformFailure {
        if (!injection.hasBefore()) {
            return;
        }
        if (!injection.before().captures().isEmpty()) {
            throw new TransformFailure("Only zero-capture hooks are supported for non-invocation before injection");
        }

        InsnList before = new InsnList();
        before.add(new MethodInsnNode(
                Opcodes.INVOKESTATIC,
                injection.before().ownerInternalName(),
                injection.before().name(),
                injection.before().descriptor(),
                false
        ));
        if (injection.before().returnsValue()) {
            before.add(popFor(Type.getReturnType(injection.before().descriptor())));
        }
        method.instructions.insertBefore(instruction, before);
    }

    private void injectGenericInvocation(
            FunctionInjectionDefinition injection,
            MethodNode method,
            MethodInsnNode invocation
    ) throws TransformFailure {
        if (injection.after() != null && injection.after().returnsValue()) {
            throw new TransformFailure("after(...) hook must return void: " + injection.after().ownerInternalName());
        }

        boolean staticInvocation = invocation.getOpcode() == Opcodes.INVOKESTATIC;
        Type receiverType = staticInvocation ? null : Type.getObjectType(invocation.owner);
        Type[] argumentTypes = Type.getArgumentTypes(invocation.desc);
        Type returnType = Type.getReturnType(invocation.desc);
        LocalAllocator locals = new LocalAllocator(method);

        int beforeResultLocal = -1;
        InsnList before = new InsnList();

        OperandLocals operands = storeInvocationOperands(before, locals, staticInvocation, receiverType, argumentTypes);
        if (injection.hasBefore()) {
            appendHookCall(before, injection.before(), operands, beforeResultLocal);
            if (injection.before().returnsValue()) {
                Type beforeReturnType = Type.getReturnType(injection.before().descriptor());
                beforeResultLocal = locals.allocate(beforeReturnType);
                before.add(new VarInsnNode(beforeReturnType.getOpcode(Opcodes.ISTORE), beforeResultLocal));
            }
        }

        LabelNode tryStart = new LabelNode();
        LabelNode tryEnd = new LabelNode();
        LabelNode handler = new LabelNode();
        LabelNode done = new LabelNode();

        if (injection.hasAfter()) {
            before.add(tryStart);
        }
        reloadInvocationOperands(before, staticInvocation, argumentTypes, operands);
        method.instructions.insertBefore(invocation, before);

        if (!injection.hasAfter()) {
            return;
        }

        InsnList after = new InsnList();
        int resultLocal = -1;
        if (returnType.getSort() != Type.VOID) {
            resultLocal = locals.allocate(returnType);
            after.add(new VarInsnNode(returnType.getOpcode(Opcodes.ISTORE), resultLocal));
        }
        after.add(tryEnd);
        appendHookCall(after, injection.after(), operands, beforeResultLocal);
        after.add(new JumpInsnNode(Opcodes.GOTO, done));

        int throwableLocal = locals.allocate(Type.getType(Throwable.class));
        after.add(handler);
        after.add(new VarInsnNode(Opcodes.ASTORE, throwableLocal));
        appendHookCall(after, injection.after(), operands, beforeResultLocal);
        after.add(new VarInsnNode(Opcodes.ALOAD, throwableLocal));
        after.add(new InsnNode(Opcodes.ATHROW));
        after.add(done);
        if (returnType.getSort() != Type.VOID) {
            after.add(new VarInsnNode(returnType.getOpcode(Opcodes.ILOAD), resultLocal));
        }

        method.instructions.insert(invocation, after);
        method.tryCatchBlocks.add(new TryCatchBlockNode(tryStart, tryEnd, handler, null));
    }

    private void injectBukkitListenerTiming(ClassNode target, MethodNode method, MethodInsnNode invocation) {
        Type[] argumentTypes = Type.getArgumentTypes(invocation.desc);
        LocalAllocator locals = new LocalAllocator(method);
        int eventLocal = locals.allocate(argumentTypes[0]);
        int registrationLocal = locals.allocate(Type.getObjectType(invocation.owner));
        int startLocal = locals.allocate(Type.LONG_TYPE);
        int throwableLocal = locals.allocate(Type.getType(Throwable.class));

        LabelNode recordingPath = new LabelNode();
        LabelNode tryStart = new LabelNode();
        LabelNode tryEnd = new LabelNode();
        LabelNode handler = new LabelNode();
        LabelNode done = new LabelNode();

        InsnList wrapper = new InsnList();
        wrapper.add(new VarInsnNode(argumentTypes[0].getOpcode(Opcodes.ISTORE), eventLocal));
        wrapper.add(new VarInsnNode(Opcodes.ASTORE, registrationLocal));
        wrapper.add(new MethodInsnNode(Opcodes.INVOKESTATIC, BRIDGE_OWNER, "isRecording", "()Z", false));
        wrapper.add(new JumpInsnNode(Opcodes.IFNE, recordingPath));
        wrapper.add(new VarInsnNode(Opcodes.ALOAD, registrationLocal));
        wrapper.add(new VarInsnNode(argumentTypes[0].getOpcode(Opcodes.ILOAD), eventLocal));
        wrapper.add(new MethodInsnNode(invocation.getOpcode(), invocation.owner, invocation.name, invocation.desc, invocation.itf));
        wrapper.add(new JumpInsnNode(Opcodes.GOTO, done));

        wrapper.add(recordingPath);
        wrapper.add(new MethodInsnNode(Opcodes.INVOKESTATIC, SYSTEM_OWNER, "nanoTime", "()J", false));
        wrapper.add(new VarInsnNode(Opcodes.LSTORE, startLocal));
        wrapper.add(tryStart);
        wrapper.add(new VarInsnNode(Opcodes.ALOAD, registrationLocal));
        wrapper.add(new VarInsnNode(argumentTypes[0].getOpcode(Opcodes.ILOAD), eventLocal));
        wrapper.add(new MethodInsnNode(invocation.getOpcode(), invocation.owner, invocation.name, invocation.desc, invocation.itf));
        wrapper.add(tryEnd);
        appendBukkitEmit(wrapper, invocation.owner, registrationLocal, startLocal);
        wrapper.add(new JumpInsnNode(Opcodes.GOTO, done));

        wrapper.add(handler);
        wrapper.add(new VarInsnNode(Opcodes.ASTORE, throwableLocal));
        appendBukkitEmit(wrapper, invocation.owner, registrationLocal, startLocal);
        wrapper.add(new VarInsnNode(Opcodes.ALOAD, throwableLocal));
        wrapper.add(new InsnNode(Opcodes.ATHROW));
        wrapper.add(done);

        method.instructions.insertBefore(invocation, wrapper);
        method.instructions.remove(invocation);
        method.tryCatchBlocks.add(new TryCatchBlockNode(tryStart, tryEnd, handler, null));
    }

    private void appendBukkitEmit(InsnList instructions, String registeredListenerOwner, int registrationLocal, int startLocal) {
        instructions.add(new VarInsnNode(Opcodes.ALOAD, registrationLocal));
        instructions.add(new FieldInsnNode(
                Opcodes.GETFIELD,
                registeredListenerOwner,
                OphanimProbeRegistry.PROBE_ID_FIELD,
                "I"
        ));
        instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, SYSTEM_OWNER, "nanoTime", "()J", false));
        instructions.add(new VarInsnNode(Opcodes.LLOAD, startLocal));
        instructions.add(new InsnNode(Opcodes.LSUB));
        instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, BRIDGE_OWNER, "emit", "(IJ)V", false));
    }

    /**
     * Optimized semantic listener timing wrapper that reads string fields from RegisteredListener
     * and emits via OphanimBridge.emitListenerTiming(String, String, String, String, long).
     * 
     * <p>This replaces the legacy probe ID wrapper. It is allocation-free because it only reads
     * stable string references assigned once during registration setup.
     */
    private void injectBukkitListenerTimingSemantic(ClassNode target, MethodNode method, MethodInsnNode invocation) {
        Type[] argumentTypes = Type.getArgumentTypes(invocation.desc);
        LocalAllocator locals = new LocalAllocator(method);
        int eventLocal = locals.allocate(argumentTypes[0]);
        int registrationLocal = locals.allocate(Type.getObjectType(invocation.owner));
        int startLocal = locals.allocate(Type.LONG_TYPE);
        int throwableLocal = locals.allocate(Type.getType(Throwable.class));
        
        // Semantic field locals
        int eventClassLocal = locals.allocate(Type.getType(String.class));
        int listenerClassLocal = locals.allocate(Type.getType(String.class));
        int executorClassLocal = locals.allocate(Type.getType(String.class));
        int pluginNameLocal = locals.allocate(Type.getType(String.class));

        LabelNode recordingPath = new LabelNode();
        LabelNode tryStart = new LabelNode();
        LabelNode tryEnd = new LabelNode();
        LabelNode handler = new LabelNode();
        LabelNode done = new LabelNode();

        InsnList wrapper = new InsnList();
        
        // Store event and registration
        wrapper.add(new VarInsnNode(argumentTypes[0].getOpcode(Opcodes.ISTORE), eventLocal));
        wrapper.add(new VarInsnNode(Opcodes.ASTORE, registrationLocal));
        
        // Check if recording is enabled
        wrapper.add(new MethodInsnNode(Opcodes.INVOKESTATIC, BRIDGE_OWNER, "isRecording", "()Z", false));
        wrapper.add(new JumpInsnNode(Opcodes.IFNE, recordingPath));
        
        // Fast path: not recording, just call the method
        wrapper.add(new VarInsnNode(Opcodes.ALOAD, registrationLocal));
        wrapper.add(new VarInsnNode(argumentTypes[0].getOpcode(Opcodes.ILOAD), eventLocal));
        wrapper.add(new MethodInsnNode(invocation.getOpcode(), invocation.owner, invocation.name, invocation.desc, invocation.itf));
        wrapper.add(new JumpInsnNode(Opcodes.GOTO, done));

        // Recording path: capture semantic fields and timing
        wrapper.add(recordingPath);
        
        // Read semantic fields from RegisteredListener (one-time off stack before invocation)
        wrapper.add(new VarInsnNode(Opcodes.ALOAD, registrationLocal));
        wrapper.add(new FieldInsnNode(Opcodes.GETFIELD, invocation.owner, "ophanim$listenerClassName", "Ljava/lang/String;"));
        wrapper.add(new VarInsnNode(Opcodes.ASTORE, listenerClassLocal));
        
        wrapper.add(new VarInsnNode(Opcodes.ALOAD, registrationLocal));
        wrapper.add(new FieldInsnNode(Opcodes.GETFIELD, invocation.owner, "ophanim$executorClassName", "Ljava/lang/String;"));
        wrapper.add(new VarInsnNode(Opcodes.ASTORE, executorClassLocal));
        
        wrapper.add(new VarInsnNode(Opcodes.ALOAD, registrationLocal));
        wrapper.add(new FieldInsnNode(Opcodes.GETFIELD, invocation.owner, "ophanim$pluginName", "Ljava/lang/String;"));
        wrapper.add(new VarInsnNode(Opcodes.ASTORE, pluginNameLocal));
        
        // Get event class name (runtime, but only when recording)
        wrapper.add(new VarInsnNode(argumentTypes[0].getOpcode(Opcodes.ILOAD), eventLocal));
        wrapper.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/lang/Object", "getClass", "()Ljava/lang/Class;", false));
        wrapper.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/lang/Class", "getName", "()Ljava/lang/String;", false));
        wrapper.add(new VarInsnNode(Opcodes.ASTORE, eventClassLocal));
        
        // Start timing
        wrapper.add(new MethodInsnNode(Opcodes.INVOKESTATIC, SYSTEM_OWNER, "nanoTime", "()J", false));
        wrapper.add(new VarInsnNode(Opcodes.LSTORE, startLocal));
        
        // Try block: invoke the actual method
        wrapper.add(tryStart);
        wrapper.add(new VarInsnNode(Opcodes.ALOAD, registrationLocal));
        wrapper.add(new VarInsnNode(argumentTypes[0].getOpcode(Opcodes.ILOAD), eventLocal));
        wrapper.add(new MethodInsnNode(invocation.getOpcode(), invocation.owner, invocation.name, invocation.desc, invocation.itf));
        wrapper.add(tryEnd);
        
        // Normal path: emit telemetry
        appendSemanticEmit(wrapper, eventClassLocal, listenerClassLocal, executorClassLocal, pluginNameLocal, startLocal);
        wrapper.add(new JumpInsnNode(Opcodes.GOTO, done));

        // Exception handler: emit telemetry then rethrow
        wrapper.add(handler);
        wrapper.add(new VarInsnNode(Opcodes.ASTORE, throwableLocal));
        appendSemanticEmit(wrapper, eventClassLocal, listenerClassLocal, executorClassLocal, pluginNameLocal, startLocal);
        wrapper.add(new VarInsnNode(Opcodes.ALOAD, throwableLocal));
        wrapper.add(new InsnNode(Opcodes.ATHROW));
        
        wrapper.add(done);

        method.instructions.insertBefore(invocation, wrapper);
        method.instructions.remove(invocation);
        method.tryCatchBlocks.add(new TryCatchBlockNode(tryStart, tryEnd, handler, null));
    }
    
    /**
     * Append semantic telemetry emission: OphanimBridge.emitListenerTiming(eventClass, listenerClass, executorClass, pluginName, duration)
     */
    private void appendSemanticEmit(
            InsnList instructions,
            int eventClassLocal,
            int listenerClassLocal,
            int executorClassLocal,
            int pluginNameLocal,
            int startLocal
    ) {
        // Load all string parameters
        instructions.add(new VarInsnNode(Opcodes.ALOAD, eventClassLocal));
        instructions.add(new VarInsnNode(Opcodes.ALOAD, listenerClassLocal));
        instructions.add(new VarInsnNode(Opcodes.ALOAD, executorClassLocal));
        instructions.add(new VarInsnNode(Opcodes.ALOAD, pluginNameLocal));
        
        // Calculate duration: System.nanoTime() - start
        instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, SYSTEM_OWNER, "nanoTime", "()J", false));
        instructions.add(new VarInsnNode(Opcodes.LLOAD, startLocal));
        instructions.add(new InsnNode(Opcodes.LSUB));
        
        // Call OphanimBridge.emitListenerTiming
        instructions.add(new MethodInsnNode(
                Opcodes.INVOKESTATIC,
                BRIDGE_OWNER,
                "emitListenerTiming",
                "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;J)V",
                false
        ));
    }

    private AbstractInsnNode popFor(Type type) {
        return type.getSize() == 2 ? new InsnNode(Opcodes.POP2) : new InsnNode(Opcodes.POP);
    }

    private OperandLocals storeInvocationOperands(
            InsnList instructions,
            LocalAllocator locals,
            boolean staticInvocation,
            Type receiverType,
            Type[] argumentTypes
    ) {
        int[] argumentLocals = new int[argumentTypes.length];
        for (int index = argumentTypes.length - 1; index >= 0; index--) {
            Type type = argumentTypes[index];
            int local = locals.allocate(type);
            argumentLocals[index] = local;
            instructions.add(new VarInsnNode(type.getOpcode(Opcodes.ISTORE), local));
        }

        int receiverLocal = -1;
        if (!staticInvocation) {
            receiverLocal = locals.allocate(receiverType);
            instructions.add(new VarInsnNode(Opcodes.ASTORE, receiverLocal));
        }
        return new OperandLocals(receiverLocal, argumentLocals);
    }

    private void reloadInvocationOperands(
            InsnList instructions,
            boolean staticInvocation,
            Type[] argumentTypes,
            OperandLocals operands
    ) {
        if (!staticInvocation) {
            instructions.add(new VarInsnNode(Opcodes.ALOAD, operands.receiverLocal()));
        }
        for (int index = 0; index < argumentTypes.length; index++) {
            Type type = argumentTypes[index];
            instructions.add(new VarInsnNode(type.getOpcode(Opcodes.ILOAD), operands.argumentLocals()[index]));
        }
    }

    private void appendHookCall(
            InsnList instructions,
            HookMethod hook,
            OperandLocals operands,
            int beforeResultLocal
    ) throws TransformFailure {
        for (CaptureSpec capture : hook.captures()) {
            Type type = Type.getType(capture.descriptor());
            switch (capture.kind()) {
                case RECEIVER -> {
                    if (operands.receiverLocal() < 0) {
                        throw new TransformFailure("@Receiver capture is invalid for static invocation");
                    }
                    instructions.add(new VarInsnNode(Opcodes.ALOAD, operands.receiverLocal()));
                }
                case ARGUMENT -> {
                    if (capture.index() < 0 || capture.index() >= operands.argumentLocals().length) {
                        throw new TransformFailure("@Argument index is outside invocation arguments: " + capture.index());
                    }
                    instructions.add(new VarInsnNode(type.getOpcode(Opcodes.ILOAD),
                            operands.argumentLocals()[capture.index()]));
                }
                case LOCAL -> {
                    if (capture.index() < 0) {
                        throw new TransformFailure("@Local ordinal capture is not implemented; use explicit local index");
                    }
                    instructions.add(new VarInsnNode(type.getOpcode(Opcodes.ILOAD), capture.index()));
                }
                case BEFORE_RESULT -> {
                    if (beforeResultLocal < 0) {
                        throw new TransformFailure("@BeforeResult capture requires a value-returning before(...) hook");
                    }
                    instructions.add(new VarInsnNode(type.getOpcode(Opcodes.ILOAD), beforeResultLocal));
                }
            }
        }
        instructions.add(new MethodInsnNode(
                Opcodes.INVOKESTATIC,
                hook.ownerInternalName(),
                hook.name(),
                hook.descriptor(),
                false
        ));
    }

    private record OperandLocals(int receiverLocal, int[] argumentLocals) {
    }
}
