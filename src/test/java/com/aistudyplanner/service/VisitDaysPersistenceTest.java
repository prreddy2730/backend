package com.aistudyplanner.service;

import com.aistudyplanner.model.entity.Student;
import com.aistudyplanner.repository.StudentRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.test.context.ActiveProfiles;

import static org.junit.jupiter.api.Assertions.*;

@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace=AutoConfigureTestDatabase.Replace.NONE)
class VisitDaysPersistenceTest {
    @Autowired StudentRepository students;
    @Autowired EntityManager em;

    @Test void rebuildsThreeDaysEvenAfterCounterWasLost() {
        var today = StudyActivity.today();
        var s = Student.builder().firebaseUid("three-day-student").fullName("Three Days").build();
        StudyActivity.record(s, today.minusDays(2));
        students.saveAndFlush(s);
        em.clear();
        s = students.findById(s.getId()).orElseThrow();
        StudyActivity.record(s, today.minusDays(1));
        em.flush();
        s.setStudyStreak(1);
        s.setLastActiveDate(today);
        em.flush();
        em.clear();
        s = students.findById(s.getId()).orElseThrow();
        StudyActivity.record(s,today);
        assertEquals(3,s.getStudyStreak());
        assertFalse(StudyActivity.record(s,today));
        assertEquals(3,s.getVisitDays().size());
        em.flush();
    }
}
