package me.stella.common.injectors.weave.transform;

import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AnnotationNode;

import java.util.List;

final class AsmAnnotations {

    private AsmAnnotations() {
    }

    static boolean hasAnnotation(List<AnnotationNode> annotations, Class<?> annotationType) {
        if (annotations == null || annotations.isEmpty()) {
            return false;
        }
        String descriptor = Type.getDescriptor(annotationType);
        for (AnnotationNode annotation : annotations) {
            if (descriptor.equals(annotation.desc)) {
                return true;
            }
        }
        return false;
    }
}
