package me.stella.common.injectors.weave.transform;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;

public final class WeaveMarkers {

    private static final String PREFIX = "ophanim$weave$";

    private WeaveMarkers() {
    }

    public static String markerFieldName(String patchId) {
        StringBuilder sanitized = new StringBuilder(PREFIX.length() + patchId.length() + 9);
        sanitized.append(PREFIX);
        for (int index = 0; index < patchId.length(); index++) {
            char value = patchId.charAt(index);
            if ((value >= 'a' && value <= 'z')
                    || (value >= 'A' && value <= 'Z')
                    || (value >= '0' && value <= '9')
                    || value == '_' || value == '$') {
                sanitized.append(value);
            } else {
                sanitized.append('$');
            }
        }
        sanitized.append('$').append(Integer.toHexString(patchId.hashCode()));
        return sanitized.toString();
    }

    public static boolean hasMarker(ClassNode node, String patchId) {
        String markerName = markerFieldName(patchId);
        for (FieldNode field : node.fields) {
            if (markerName.equals(field.name) && "I".equals(field.desc)) {
                return true;
            }
        }
        return false;
    }

    public static void addMarker(ClassNode node, String patchId) {
        if (hasMarker(node, patchId)) {
            return;
        }
        node.fields.add(new FieldNode(
                Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL | Opcodes.ACC_SYNTHETIC,
                markerFieldName(patchId),
                "I",
                null,
                1
        ));
    }
}
