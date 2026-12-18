package com.aistudyplanner.controller;

import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import java.util.*;
import static com.aistudyplanner.controller.RoomMediaController.*;
import static org.junit.jupiter.api.Assertions.*;

class RoomMediaControllerTest {
    @Test void targetsOneDeviceAndDropsDepartedMembers() {
        var controller = new RoomMediaController(null, null);
        UUID room = UUID.randomUUID(), a = UUID.randomUUID(), b = UUID.randomUUID();
        UUID first = UUID.randomUUID(), second = UUID.randomUUID(), third = UUID.randomUUID();
        var both = Set.of(a, b);
        var offer = new Signal(second, UUID.randomUUID(), "offer", "example");
        var host = new Update(first, true, false, true, List.of(offer));
        var guest = new Update(second, false, false, false, List.of());
        assertTrue(controller.exchange(room, a, both, host).isEmpty());
        assertEquals(offer, controller.exchange(room, b, both, guest).get(0).signal());
        var other = new Update(third, false, false, false, List.of());
        assertTrue(controller.exchange(room, a, both, other).stream().allMatch(p -> p.signal() == null));
        assertThrows(AccessDeniedException.class, () -> controller.exchange(room, b, both, host));
        assertTrue(controller.exchange(room, b, Set.of(b), guest).isEmpty());
        assertTrue(controller.exchange(UUID.randomUUID(), a, both, host).isEmpty());
        controller.exchange(room, b, both, guest);
        controller.removeDevice(room, a, second);
        assertFalse(controller.exchange(room, a, both, host).isEmpty());
        controller.removeDevice(room, b, second);
        assertTrue(controller.exchange(room, a, both, host).isEmpty());
    }
}
