package com.aistudyplanner.service;

import com.aistudyplanner.model.entity.Timetable;
import com.aistudyplanner.model.entity.TimetableSlot;
import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class MoveSessionTest {
    final LocalDate monday = LocalDate.of(2026,12,14);
    final LocalDateTime now = monday.atTime(8,0);
    final TimetableSlot slot = TimetableSlot.builder().slotDate(monday).startTime(LocalTime.of(9,0))
        .endTime(LocalTime.of(9,45)).build();
    final TimetableSlot next = TimetableSlot.builder().dayOfWeek(1).startTime(LocalTime.of(10,0))
        .endTime(LocalTime.of(11,0)).build();
    final Timetable plan = Timetable.builder().weekStartDate(monday).slots(List.of(slot,next)).build();

    @Test void preservesLengthAndWeekAcrossWeeks() {
        TimetableService.moveWithinPlan(plan,slot,monday.plusDays(8),LocalTime.of(10,0),now);
        assertEquals(monday.plusDays(8), slot.getSlotDate());
        assertEquals(1,slot.getDayOfWeek());
        assertEquals(LocalTime.of(10,45),slot.getEndTime());
    }
    @Test void rejectsOverlapButAllowsTouching() {
        assertThrows(IllegalArgumentException.class,()->TimetableService.moveWithinPlan(plan,slot,monday.plusDays(1),LocalTime.of(9,16),now));
        assertEquals(monday,slot.getSlotDate());
        TimetableService.moveWithinPlan(plan,slot,monday.plusDays(1),LocalTime.of(9,15),now);
        assertEquals(next.getStartTime(),slot.getEndTime());
    }
    @Test void rejectsPastMidnightAndCompleted(){
        for(LocalTime time:List.of(LocalTime.of(7,0),LocalTime.of(23,40)))
            assertThrows(IllegalArgumentException.class,()->TimetableService.moveWithinPlan(plan,slot,monday,time,now));
        slot.setIsCompleted(true);
        assertThrows(IllegalArgumentException.class,()->TimetableService.moveWithinPlan(plan,slot,monday,LocalTime.NOON,now));
    }
}
