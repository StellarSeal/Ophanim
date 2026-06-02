package me.stella.common.injectors.weave.resolve;

import java.util.ArrayList;
import java.util.List;

public final class ResolutionDiagnostics {

    private final List<String> messages = new ArrayList<>();

    public void add(String message) {
        messages.add(message);
    }

    public List<String> messages() {
        return List.copyOf(messages);
    }

    public boolean empty() {
        return messages.isEmpty();
    }

    @Override
    public String toString() {
        return String.join(System.lineSeparator(), messages);
    }
}
