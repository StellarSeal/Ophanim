package me.stella.common.injectors.weave.verify;

import me.stella.common.injectors.weave.model.PatchDefinition;
import me.stella.common.injectors.weave.model.PatchValidationResult;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class PatchValidator {

    private final HotPathSafetyVerifier hotPathSafetyVerifier = new HotPathSafetyVerifier();

    public PatchValidationResult validate(Collection<PatchDefinition> patches) {
        PatchValidationResult.Builder result = PatchValidationResult.builder();
        Set<String> ids = new HashSet<>();

        for (PatchDefinition patch : patches) {
            if (!ids.add(patch.id())) {
                result.error("Duplicate patch id: " + patch.id());
            }
            if (patch.target().internalName().isBlank()) {
                result.error("Patch " + patch.id() + " has no target internal name");
            }
            if (patch.isFunctionInjection()) {
                if (patch.functionInjection().hasBefore() && patch.functionInjection().before() == null) {
                    result.error("Patch " + patch.id() + " requires before(...) hook");
                }
                if (patch.functionInjection().hasAfter() && patch.functionInjection().after() == null) {
                    result.error("Patch " + patch.id() + " requires after(...) hook");
                }
                List<String> hotPathErrors = new ArrayList<>();
                hotPathSafetyVerifier.verify(patch, hotPathErrors);
                for (String error : hotPathErrors) {
                    result.error(error);
                }
            }
        }
        return result.build();
    }
}
