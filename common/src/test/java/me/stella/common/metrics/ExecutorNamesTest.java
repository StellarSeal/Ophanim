package me.stella.common.metrics;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ExecutorNamesTest {

    @Test
    void stripsHiddenAndLambdaSuffixes() {
        assertEquals("a.B", ExecutorNames.normalize("a.B$$Lambda$14/0x0000000800c03000"));
        assertEquals("a.B", ExecutorNames.normalize("a.B$$Lambda/0x000001234"));
        assertEquals("a.B", ExecutorNames.normalize("a.B/0x00000008001"));
        assertEquals("a.B$Inner", ExecutorNames.normalize("a.B$Inner"));
        assertEquals("", ExecutorNames.normalize(null));
    }
}
