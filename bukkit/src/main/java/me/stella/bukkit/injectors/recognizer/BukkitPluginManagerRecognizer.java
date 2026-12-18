package me.stella.bukkit.injectors.recognizer;

import me.stella.common.injectors.weave.model.PatchDefinition;
import me.stella.common.injectors.weave.resolve.PlatformTargetRecognizer;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

public final class BukkitPluginManagerRecognizer implements PlatformTargetRecognizer {

    private static final String PATCH_ID = "bukkit.simple-plugin-manager.call-event.listener-timing-semantic";
    private static final String PLUGIN_MANAGER = "org/bukkit/plugin/PluginManager";
    private static final String REGISTERED_LISTENER = "org/bukkit/plugin/RegisteredListener";
    private static final String CALL_EVENT_DESC = "(Lorg/bukkit/event/Event;)V";

    @Override
    public int confidence(PatchDefinition patch, ClassNode candidate) {
        if (!PATCH_ID.equals(patch.id())) {
            return 0;
        }

        int score = 0;
        if (candidate.interfaces != null && candidate.interfaces.contains(PLUGIN_MANAGER)) {
            score += 30;
        }
        if (candidate.name.endsWith("SimplePluginManager")) {
            score += 25;
        }
        if (containsListenerDispatch(candidate)) {
            score += 45;
        }
        return score;
    }

    @Override
    public String reason(PatchDefinition patch, ClassNode candidate) {
        return PATCH_ID.equals(patch.id())
                ? "Bukkit PluginManager listener dispatch recognizer"
                : "";
    }

    private boolean containsListenerDispatch(ClassNode candidate) {
        for (MethodNode method : candidate.methods) {
            if (!"callEvent".equals(method.name) || !CALL_EVENT_DESC.equals(method.desc)) {
                continue;
            }
            for (AbstractInsnNode instruction = method.instructions.getFirst();
                 instruction != null;
                 instruction = instruction.getNext()) {
                if (instruction instanceof MethodInsnNode methodInsn
                        && REGISTERED_LISTENER.equals(methodInsn.owner)
                        && "callEvent".equals(methodInsn.name)
                        && CALL_EVENT_DESC.equals(methodInsn.desc)) {
                    return true;
                }
            }
        }
        return false;
    }
}
