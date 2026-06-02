package me.stella.common.injectors.weave.model;

import java.util.ArrayList;
import java.util.List;

public record PatchValidationResult(List<String> errors, List<String> warnings) {

    public PatchValidationResult {
        errors = List.copyOf(errors);
        warnings = List.copyOf(warnings);
    }

    public boolean valid() {
        return errors.isEmpty();
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private final List<String> errors = new ArrayList<>();
        private final List<String> warnings = new ArrayList<>();

        public Builder error(String error) {
            errors.add(error);
            return this;
        }

        public Builder warning(String warning) {
            warnings.add(warning);
            return this;
        }

        public PatchValidationResult build() {
            return new PatchValidationResult(errors, warnings);
        }
    }
}
