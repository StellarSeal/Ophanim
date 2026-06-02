package me.stella.common.injectors.weave.model;

import me.stella.common.injectors.weave.annotation.values.PatchMode;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

public final class PatchRegistry {

    private final List<PatchDefinition> patches;

    private PatchRegistry(List<PatchDefinition> patches) {
        this.patches = List.copyOf(patches);
    }

    public static PatchRegistry of(Class<?>... patchClasses) {
        List<PatchDefinition> definitions = new ArrayList<>(patchClasses.length);
        PatchDefinitionFactory factory = new PatchDefinitionFactory();
        for (Class<?> patchClass : patchClasses) {
            definitions.add(factory.create(patchClass));
        }
        definitions.sort(Comparator
                .comparingInt((PatchDefinition definition) -> definition.mode() == PatchMode.CLASS_FORK ? 0 : 1)
                .thenComparingInt(PatchDefinition::priority)
                .thenComparing(PatchDefinition::id));
        return new PatchRegistry(definitions);
    }

    public static PatchRegistry empty() {
        return new PatchRegistry(List.of());
    }

    public PatchRegistry plus(PatchRegistry other) {
        List<PatchDefinition> merged = new ArrayList<>(patches.size() + other.patches.size());
        merged.addAll(patches);
        merged.addAll(other.patches);
        merged.sort(Comparator
                .comparingInt((PatchDefinition definition) -> definition.mode() == PatchMode.CLASS_FORK ? 0 : 1)
                .thenComparingInt(PatchDefinition::priority)
                .thenComparing(PatchDefinition::id));
        return new PatchRegistry(merged);
    }

    public Collection<PatchDefinition> patches() {
        return patches;
    }
}
