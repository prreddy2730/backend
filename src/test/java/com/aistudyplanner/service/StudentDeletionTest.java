package com.aistudyplanner.service;

import com.aistudyplanner.model.entity.*;
import com.aistudyplanner.repository.*;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

import java.time.OffsetDateTime;

import static org.junit.jupiter.api.Assertions.*;

@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(StudentService.class)
@DisplayName("Student Account & Subject Deletion StudyRoom Cleanup Tests")
class StudentDeletionTest {

    @Autowired private StudentService studentService;
    @Autowired private StudentRepository studentRepository;
    @Autowired private SubjectRepository subjectRepository;
    @Autowired private StudyRoomRepository studyRoomRepository;
    @Autowired private StudyRoomParticipantRepository participantRepository;
    @Autowired private StudyRoomMessageRepository messageRepository;
    @Autowired private EntityManager em;

    @Test
    @DisplayName("Deleting subject detaches study rooms and deleting host/peer removes accounts cleanly")
    void deletesSubjectAndAccountsWithStudyRoomsAndMessages() {
        Student host = studentRepository.saveAndFlush(Student.builder()
                .firebaseUid("del-host-uid")
                .email("del-host@example.com")
                .fullName("Host Student")
                .build());
        Student peer = studentRepository.saveAndFlush(Student.builder()
                .firebaseUid("del-peer-uid")
                .email("del-peer@example.com")
                .fullName("Peer Student")
                .build());
        StudyActivity.record(host, StudyActivity.today());
        StudyActivity.record(peer, StudyActivity.today());

        Subject subject = subjectRepository.saveAndFlush(Subject.builder()
                .student(host)
                .subjectName("Linear Algebra")
                .difficultyLevel(4)
                .build());

        StudyRoom room = studyRoomRepository.saveAndFlush(StudyRoom.builder()
                .roomCode("DEL-TEST1")
                .owner(host)
                .subject(subject)
                .subjectName("Linear Algebra")
                .topic("Eigenvalues")
                .status("ACTIVE")
                .expiresAt(OffsetDateTime.now().plusMinutes(50))
                .build());

        participantRepository.saveAndFlush(StudyRoomParticipant.builder()
                .room(room).student(host).studentName("Host Student").isOwner(true).build());
        participantRepository.saveAndFlush(StudyRoomParticipant.builder()
                .room(room).student(peer).studentName("Peer Student").isOwner(false).build());

        messageRepository.saveAndFlush(StudyRoomMessage.builder()
                .room(room).sender(host).senderName("Host Student").message("Welcome").isAi(false).build());
        messageRepository.saveAndFlush(StudyRoomMessage.builder()
                .room(room).sender(peer).senderName("Peer Student").message("Hi host").isAi(false).build());

        em.flush();
        em.clear();

        assertDoesNotThrow(() -> studentService.deleteSubject(host.getId(), subject.getId()));
        em.flush();
        em.clear();

        StudyRoom afterSubjectDelete = studyRoomRepository.findById(room.getId()).orElseThrow();
        assertNull(afterSubjectDelete.getSubject());

        em.clear();
        assertDoesNotThrow(() -> studentService.deleteAccount(peer.getId()));
        em.flush();
        em.clear();
        assertFalse(studentRepository.findById(peer.getId()).isPresent());

        assertDoesNotThrow(() -> studentService.deleteAccount(host.getId()));
        em.flush();
        em.clear();
        assertFalse(studentRepository.findById(host.getId()).isPresent());
        assertFalse(studyRoomRepository.findById(room.getId()).isPresent());
    }
}
