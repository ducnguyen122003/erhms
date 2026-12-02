package com.erhms.workspace;

import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class SelfCheckInRulesTest {
    @Test
    void checkInOpensThirtyMinutesBeforeTheSessionAndClosesWhenItEnds() {
        OffsetDateTime start = OffsetDateTime.parse("2026-12-01T08:00:00+07:00"), end = start.plusHours(2);
        assertEquals("NOT_YET", SelfCheckInService.window(start, end, start.minusMinutes(31)));
        assertEquals("OPEN", SelfCheckInService.window(start, end, start.minusMinutes(30)));
        assertEquals("OPEN", SelfCheckInService.window(start, end, start.plusMinutes(50)));
        assertEquals("OPEN", SelfCheckInService.window(start, end, end));
        assertEquals("ENDED", SelfCheckInService.window(start, end, end.plusSeconds(1)));
    }

    @Test
    void codesAreRandomReadableAndTypedInputIsNormalised() {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 500; i++) {
            String code = SelfCheckInService.randomCode();
            assertTrue(code.matches("[ABCDEFGHJKMNPQRSTUVWXYZ23456789]{6}"), code);
            seen.add(code);
        }
        assertTrue(seen.size() > 490, "codes should practically never repeat");
        assertEquals("K7M2QX", SelfCheckInService.normalize(Map.of("code", " k7m-2qx ")));
        assertThrows(WorkflowException.class, () -> SelfCheckInService.normalize(Map.of("code", "K7M2Q")));
        assertThrows(WorkflowException.class, () -> SelfCheckInService.normalize(Map.of("code", "")));
        assertThrows(WorkflowException.class, () -> SelfCheckInService.normalize(Map.of("code", 123456)));
    }
}
