package com.aistudyplanner.service;

import com.aistudyplanner.model.dto.request.StudyRoomMessageRequest;
import com.aistudyplanner.model.dto.response.StudyRoomMessageResponse;
import com.aistudyplanner.model.dto.response.StudyRoomResponse;
import com.aistudyplanner.model.entity.Student;
import com.aistudyplanner.model.entity.StudyRoom;
import com.aistudyplanner.model.entity.StudyRoomMessage;
import com.aistudyplanner.model.entity.StudyRoomParticipant;
import com.aistudyplanner.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("StudyRoom Access Control Security Tests")
class StudyRoomSecurityTest {

    @Mock private StudyRoomRepository studyRoomRepository;
    @Mock private StudyRoomParticipantRepository participantRepository;
    @Mock private StudyRoomMessageRepository messageRepository;
    @Mock private StudentRepository studentRepository;
    @Mock private SubjectRepository subjectRepository;
    @Mock private GroqService groqService;

    @InjectMocks
    private StudyRoomService studyRoomService;

    private Student owner;
    private Student outsider;
    private Student joinedPeer;
    private StudyRoom room;

    @BeforeEach
    void setUp() {
        owner = Student.builder().id(UUID.randomUUID()).fullName("Room Host").build();
        outsider = Student.builder().id(UUID.randomUUID()).fullName("Outsider").build();
        joinedPeer = Student.builder().id(UUID.randomUUID()).fullName("Joined Peer").build();

        room = StudyRoom.builder()
                .id(UUID.randomUUID())
                .roomCode("CS101-AB12")
                .owner(owner)
                .subjectName("Algorithms")
                .topic("Graph Traversal")
                .durationMinutes(50)
                .maxParticipants(4)
                .status("ACTIVE")
                .expiresAt(OffsetDateTime.now().plusMinutes(40))
                .build();
    }

    @Test
    @DisplayName("Blocks non-member from reading room details, messages, or posting messages")
    void blocksOutsiderFromRoomEndpoints() {
        when(studyRoomRepository.findByRoomCodeIgnoreCase("CS101-AB12")).thenReturn(Optional.of(room));
        when(participantRepository.findByRoomIdAndStudentId(room.getId(), outsider.getId())).thenReturn(Optional.empty());
        when(studentRepository.findById(outsider.getId())).thenReturn(Optional.of(outsider));

        assertThatThrownBy(() -> studyRoomService.getRoomByCode(outsider.getId(), "CS101-AB12"))
                .isInstanceOf(AccessDeniedException.class);

        assertThatThrownBy(() -> studyRoomService.getMessages(outsider.getId(), "CS101-AB12"))
                .isInstanceOf(AccessDeniedException.class);

        StudyRoomMessageRequest msgReq = StudyRoomMessageRequest.builder().message("Snoop").build();
        assertThatThrownBy(() -> studyRoomService.sendMessage(outsider.getId(), "CS101-AB12", msgReq))
                .isInstanceOf(AccessDeniedException.class);

        verify(messageRepository, never()).findTop100ByRoomIdOrderByCreatedAtDesc(any());
        verify(messageRepository, never()).save(any());
    }

    @Test
    @DisplayName("Allows joined participant to read room details and messages")
    void allowsJoinedParticipant() {
        StudyRoomParticipant participant = StudyRoomParticipant.builder()
                .id(UUID.randomUUID())
                .room(room)
                .student(joinedPeer)
                .studentName(joinedPeer.getFullName())
                .isOwner(false)
                .build();
        StudyRoomMessage msg = StudyRoomMessage.builder()
                .id(UUID.randomUUID())
                .room(room)
                .sender(owner)
                .senderName("Room Host")
                .message("Welcome")
                .isAi(false)
                .build();

        when(studyRoomRepository.findByRoomCodeIgnoreCase("CS101-AB12")).thenReturn(Optional.of(room));
        when(participantRepository.findByRoomIdAndStudentId(room.getId(), joinedPeer.getId()))
                .thenReturn(Optional.of(participant));
        when(participantRepository.findAllByRoomIdOrderByJoinedAtAsc(room.getId())).thenReturn(List.of(participant));
        when(messageRepository.findTop100ByRoomIdOrderByCreatedAtDesc(room.getId())).thenReturn(List.of(msg));

        StudyRoomResponse roomResp = studyRoomService.getRoomByCode(joinedPeer.getId(), "CS101-AB12");
        List<StudyRoomMessageResponse> messages = studyRoomService.getMessages(joinedPeer.getId(), "CS101-AB12");

        assertThat(roomResp.getRoomCode()).isEqualTo("CS101-AB12");
        assertThat(messages).hasSize(1);
        assertThat(messages.get(0).getMessage()).isEqualTo("Welcome");
    }

    @Test
    @DisplayName("Active room listing queries only rooms the caller owns or joined")
    void activeRoomsScopedToCaller() {
        when(studyRoomRepository.findActiveRoomsForStudent(outsider.getId())).thenReturn(List.of());

        List<StudyRoomResponse> result = studyRoomService.getActiveRooms(outsider.getId());

        assertThat(result).isEmpty();
        verify(studyRoomRepository).findActiveRoomsForStudent(outsider.getId());
        verify(studyRoomRepository, never()).findActiveRooms();
    }

    @Test
    @DisplayName("Requires host to rejoin via participant list after leaving before reading room")
    void departedOwnerMustRejoinParticipantList() {
        when(studyRoomRepository.findByRoomCodeIgnoreCase("CS101-AB12")).thenReturn(Optional.of(room));
        when(participantRepository.findByRoomIdAndStudentId(room.getId(), owner.getId())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> studyRoomService.getRoomByCode(owner.getId(), "CS101-AB12"))
                .isInstanceOf(AccessDeniedException.class);
    }
}
