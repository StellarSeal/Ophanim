package me.stella.common.metrics;

import java.util.Objects;

/**
 * Semantic identity of a metric source. Strings and primitives only, so an id never retains a plugin classloader.
 * Equality is structural, which makes ids usable as registry keys.
 */
public sealed interface ComponentId {

    /** Owning plugin name, or the empty string when the component belongs to no plugin. */
    String plugin();

    record ListenerId(String plugin, String declaringClass, String method, String eventType, String priority)
            implements ComponentId {
        public ListenerId {
            Objects.requireNonNull(plugin, "plugin");
            Objects.requireNonNull(declaringClass, "declaringClass");
            Objects.requireNonNull(method, "method");
            Objects.requireNonNull(eventType, "eventType");
            Objects.requireNonNull(priority, "priority");
        }
    }

    record PacketId(String direction, String packetClass) implements ComponentId {
        public PacketId {
            Objects.requireNonNull(direction, "direction");
            Objects.requireNonNull(packetClass, "packetClass");
        }

        @Override
        public String plugin() {
            return "";
        }
    }

    record TaskId(String plugin, String taskClass, boolean sync) implements ComponentId {
        public TaskId {
            Objects.requireNonNull(plugin, "plugin");
            Objects.requireNonNull(taskClass, "taskClass");
        }
    }

    record TickPhaseId(String phase) implements ComponentId {
        public TickPhaseId {
            Objects.requireNonNull(phase, "phase");
        }

        @Override
        public String plugin() {
            return "";
        }
    }

    record JvmStallId(String category, String detail) implements ComponentId {
        public JvmStallId {
            Objects.requireNonNull(category, "category");
            Objects.requireNonNull(detail, "detail");
        }

        @Override
        public String plugin() {
            return "";
        }
    }
}
