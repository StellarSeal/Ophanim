package me.stella.common.injectors.weave.match;

import me.stella.common.injectors.weave.model.StatementSelector;
import me.stella.common.injectors.weave.transform.TransformFailure;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;

import java.util.List;

public interface StatementMatcher {
    List<AbstractInsnNode> find(ClassNode owner, MethodNode method, StatementSelector selector) throws TransformFailure;
}
