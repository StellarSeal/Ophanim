package me.stella.common.injectors.weave.model;

import me.stella.common.injectors.weave.annotation.Argument;
import me.stella.common.injectors.weave.annotation.At;
import me.stella.common.injectors.weave.annotation.BeforeResult;
import me.stella.common.injectors.weave.annotation.Declaration;
import me.stella.common.injectors.weave.annotation.InjectFunction;
import me.stella.common.injectors.weave.annotation.values.InjectionMode;
import me.stella.common.injectors.weave.annotation.Invocation;
import me.stella.common.injectors.weave.annotation.Local;
import me.stella.common.injectors.weave.annotation.MethodTarget;
import me.stella.common.injectors.weave.annotation.OphanimPatch;
import me.stella.common.injectors.weave.annotation.values.PatchMode;
import me.stella.common.injectors.weave.annotation.Receiver;
import me.stella.common.injectors.weave.annotation.Target;
import org.objectweb.asm.Type;

import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class PatchDefinitionFactory {

    public PatchDefinition create(Class<?> patchClass) {
        OphanimPatch patch = patchClass.getAnnotation(OphanimPatch.class);
        if (patch == null) {
            throw new IllegalArgumentException("Patch class is missing @OphanimPatch: " + patchClass.getName());
        }

        TargetSelector target = targetSelector(patch.target());
        String patchInternalName = Type.getInternalName(patchClass);
        ClassForkDefinition classFork = null;
        FunctionInjectionDefinition functionInjection = null;

        if (patch.mode() == PatchMode.CLASS_FORK) {
            classFork = new ClassForkDefinition(patchClass, patchInternalName);
        } else if (patch.mode() == PatchMode.FUNCTION_INJECTION) {
            functionInjection = functionInjection(patchClass, patchInternalName);
        }

        return new PatchDefinition(
                patch.id(),
                patch.mode(),
                target,
                patch.priority(),
                patch.required(),
                patchClass,
                patchInternalName,
                classFork,
                functionInjection
        );
    }

    private TargetSelector targetSelector(Target target) {
        String internalName = !target.internalName().isBlank()
                ? target.internalName()
                : internalName(target.value());
        if (internalName.isBlank()) {
            throw new IllegalArgumentException("@Target requires value or internalName");
        }
        return new TargetSelector(target.value() == void.class ? internalName.replace('/', '.') : target.value().getName(),
                internalName, target.smart(), target.smartPolicy());
    }

    private FunctionInjectionDefinition functionInjection(Class<?> patchClass, String patchInternalName) {
        InjectFunction injectFunction = patchClass.getAnnotation(InjectFunction.class);
        if (injectFunction == null) {
            throw new IllegalArgumentException("FUNCTION_INJECTION patch requires @InjectFunction: " + patchClass.getName());
        }

        HookMethod before = null;
        HookMethod after = null;
        if (injectFunction.inject() == InjectionMode.BEFORE || injectFunction.inject() == InjectionMode.BEFORE_AND_AFTER) {
            before = hookMethod(patchClass, patchInternalName, "before");
        }
        if (injectFunction.inject() == InjectionMode.AFTER || injectFunction.inject() == InjectionMode.BEFORE_AND_AFTER) {
            after = hookMethod(patchClass, patchInternalName, "after");
        }

        return new FunctionInjectionDefinition(
                patchClass,
                patchInternalName,
                methodSelector(injectFunction.method()),
                statementSelector(injectFunction.at()),
                injectFunction.inject(),
                injectFunction.ordinal(),
                injectFunction.requireUnique(),
                before,
                after
        );
    }

    private HookMethod hookMethod(Class<?> patchClass, String patchInternalName, String name) {
        Method[] matches = Arrays.stream(patchClass.getDeclaredMethods())
                .filter(method -> method.getName().equals(name))
                .toArray(Method[]::new);
        if (matches.length != 1) {
            throw new IllegalArgumentException("Patch " + patchClass.getName()
                    + " must declare exactly one " + name + "(...) hook");
        }

        Method method = matches[0];
        if (!Modifier.isStatic(method.getModifiers())) {
            throw new IllegalArgumentException("Hook method must be static: " + patchClass.getName() + "." + name);
        }
        return new HookMethod(
                patchInternalName,
                name,
                Type.getMethodDescriptor(method),
                Type.getDescriptor(method.getReturnType()),
                captures(method)
        );
    }

    private List<CaptureSpec> captures(Method method) {
        Annotation[][] parameterAnnotations = method.getParameterAnnotations();
        Class<?>[] parameterTypes = method.getParameterTypes();
        List<CaptureSpec> captures = new ArrayList<>(parameterTypes.length);

        for (int index = 0; index < parameterTypes.length; index++) {
            Annotation[] annotations = parameterAnnotations[index];
            String descriptor = Type.getDescriptor(parameterTypes[index]);
            CaptureSpec capture = null;

            for (Annotation annotation : annotations) {
                if (annotation instanceof Receiver) {
                    capture = CaptureSpec.receiver(descriptor);
                    break;
                }
                if (annotation instanceof Argument argument) {
                    capture = CaptureSpec.argument(argument.index(), descriptor);
                    break;
                }
                if (annotation instanceof Local local) {
                    capture = CaptureSpec.local(local.index(), local.ordinal(), descriptor);
                    break;
                }
                if (annotation instanceof BeforeResult) {
                    capture = CaptureSpec.beforeResult(descriptor);
                    break;
                }
            }

            if (capture == null) {
                throw new IllegalArgumentException("Hook parameter " + index + " of "
                        + method.getDeclaringClass().getName() + "." + method.getName()
                        + " must declare a capture annotation");
            }
            captures.add(capture);
        }
        return captures;
    }

    private MethodSelector methodSelector(MethodTarget method) {
        String descriptor = method.descriptor().isBlank()
                ? methodDescriptor(method.returnType(), method.parameterTypes())
                : method.descriptor();
        return new MethodSelector(method.name(), descriptor);
    }

    private StatementSelector statementSelector(At at) {
        return switch (at.kind()) {
            case INVOCATION -> StatementSelector.invocation(invocationSelector(at.invocation()));
            case DECLARATION -> StatementSelector.declaration(declarationSelector(at.declaration()));
            case OPCODE -> StatementSelector.opcode(opcodeSelector(at.opcode()));
        };
    }

    private InvocationSelector invocationSelector(Invocation invocation) {
        String owner = !invocation.ownerInternalName().isBlank()
                ? invocation.ownerInternalName()
                : internalName(invocation.owner());
        if (owner.isBlank()) {
            throw new IllegalArgumentException("@Invocation requires owner or ownerInternalName");
        }
        if (invocation.name().isBlank()) {
            throw new IllegalArgumentException("@Invocation requires method name");
        }
        String descriptor = invocation.descriptor().isBlank()
                ? methodDescriptor(invocation.returnType(), invocation.parameterTypes())
                : invocation.descriptor();
        return new InvocationSelector(owner, invocation.name(), descriptor, invocation.invokeKind());
    }

    private DeclarationSelector declarationSelector(Declaration declaration) {
        String descriptor = !declaration.descriptor().isBlank()
                ? declaration.descriptor()
                : descriptor(declaration.type());
        if (descriptor.isBlank()) {
            throw new IllegalArgumentException("@Declaration requires type or descriptor");
        }
        return new DeclarationSelector(descriptor, declaration.localOrdinal(), declaration.debugName());
    }

    private OpcodeSelector opcodeSelector(me.stella.common.injectors.weave.annotation.Opcode opcode) {
        return new OpcodeSelector(opcode.keyword(), opcode.opcode(), opcode.ordinal());
    }

    private String methodDescriptor(Class<?> returnType, Class<?>[] parameterTypes) {
        Type[] arguments = Arrays.stream(parameterTypes).map(Type::getType).toArray(Type[]::new);
        return Type.getMethodDescriptor(Type.getType(returnType), arguments);
    }

    private String internalName(Class<?> type) {
        return type == void.class ? "" : Type.getInternalName(type);
    }

    private String descriptor(Class<?> type) {
        return type == void.class ? "" : Type.getDescriptor(type);
    }
}
