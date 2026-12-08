package org.geysermc.geyser.api.block.custom;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CustomBlockBreakProgressTest {
    @Test
    void acceptsProgressWithinRange() {
        assertDoesNotThrow(() -> new CustomBlockBreakProgress(0.0f, false));
        assertDoesNotThrow(() -> new CustomBlockBreakProgress(1.0f, true));
    }

    @Test
    void rejectsProgressOutsideRange() {
        assertThrows(IllegalArgumentException.class, () -> new CustomBlockBreakProgress(-0.01f, false));
        assertThrows(IllegalArgumentException.class, () -> new CustomBlockBreakProgress(1.01f, false));
        assertThrows(IllegalArgumentException.class, () -> new CustomBlockBreakProgress(Float.NaN, false));
        assertThrows(IllegalArgumentException.class, () -> new CustomBlockBreakProgress(Float.POSITIVE_INFINITY, false));
    }
}
