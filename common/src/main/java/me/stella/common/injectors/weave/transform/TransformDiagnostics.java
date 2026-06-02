package me.stella.common.injectors.weave.transform;

import java.util.ArrayList;
import java.util.List;

public final class TransformDiagnostics {

    private final List<String> messages = new ArrayList<>();

    public void add(String message) {
        messages.add(message);
    }

    public void add(String patchId, String message) {
        messages.add("[" + patchId + "] " + message);
    }

    public boolean empty() {
        return messages.isEmpty();
    }

    public List<String> messages() {
        return List.copyOf(messages);
    }

    @Override
    public String toString() {
        return String.join(System.lineSeparator(), messages);
    }
}
