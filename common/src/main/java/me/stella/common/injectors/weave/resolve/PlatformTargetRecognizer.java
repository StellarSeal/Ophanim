package me.stella.common.injectors.weave.resolve;

import me.stella.common.injectors.weave.model.PatchDefinition;
import org.objectweb.asm.tree.ClassNode;

public interface PlatformTargetRecognizer {
    int confidence(PatchDefinition patch, ClassNode candidate);

    String reason(PatchDefinition patch, ClassNode candidate);
}
