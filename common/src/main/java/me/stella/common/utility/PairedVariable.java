package me.stella.common.utility;

public record PairedVariable<K, V>(K left, V right) {
    public static <K, V> PairedVariable<K, V> from(K left, V right) {
        return (new PairedVariable<>(left, right));
    }
}

