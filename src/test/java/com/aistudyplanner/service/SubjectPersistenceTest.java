package com.aistudyplanner.service;

import com.aistudyplanner.model.MaterialType;
import com.aistudyplanner.model.dto.request.SubjectRequest;
import com.aistudyplanner.model.dto.response.SubjectResponse;
import com.aistudyplanner.model.entity.Student;
import com.aistudyplanner.model.entity.Subject;
import com.aistudyplanner.repository.StudentRepository;
import com.aistudyplanner.repository.SubjectRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Subject Color, Target Hours & MaterialType Parity Tests")
class SubjectPersistenceTest {

    @Mock private StudentRepository studentRepository;
    @Mock private SubjectRepository subjectRepository;

    @InjectMocks
    private StudentService studentService;

    @Test
    @DisplayName("Persists and returns color and targetHours on create and update")
    void persistsColorAndTargetHours() {
        UUID studentId = UUID.randomUUID();
        UUID subjectId = UUID.randomUUID();
        Student student = Student.builder().id(studentId).firebaseUid("uid-1").build();

        when(studentRepository.findById(studentId)).thenReturn(Optional.of(student));
        when(subjectRepository.findByStudentIdAndSubjectNameIgnoreCase(studentId, "Linear Algebra"))
                .thenReturn(Optional.empty());
        when(subjectRepository.save(any(Subject.class))).thenAnswer(inv -> {
            Subject s = inv.getArgument(0);
            if (s.getId() == null) s.setId(subjectId);
            return s;
        });

        SubjectRequest createReq = SubjectRequest.builder()
                .subjectName("Linear Algebra")
                .color("#14b8a6")
                .targetHours(25)
                .build();

        SubjectResponse created = studentService.createSubject(studentId, createReq);
        assertThat(created.getColor()).isEqualTo("#14b8a6");
        assertThat(created.getTargetHours()).isEqualTo(25);

        Subject stored = Subject.builder()
                .id(subjectId)
                .student(student)
                .subjectName("Linear Algebra")
                .color("#14b8a6")
                .targetHours(25)
                .build();
        when(subjectRepository.findById(subjectId)).thenReturn(Optional.of(stored));

        SubjectRequest updateReq = SubjectRequest.builder()
                .subjectName("Linear Algebra II")
                .color("#ef4444")
                .clearTargetHours(true)
                .build();
        SubjectResponse updated = studentService.updateSubject(studentId, subjectId, updateReq);
        assertThat(updated.getColor()).isEqualTo("#ef4444");
        assertThat(updated.getTargetHours()).isNull();
    }

    @Test
    @DisplayName("Backend MaterialType enum includes all mobile and web material types")
    void materialTypeCoversAllMobileTypes() {
        for (String name : new String[]{"PDF", "DOC", "DOCX", "IMAGE", "NOTES", "ASSIGNMENT",
                "DOCUMENT", "VIDEO", "LINK", "PAST_PAPER", "SYLLABUS", "OTHER"}) {
            assertThat(MaterialType.valueOf(name)).isNotNull();
        }
    }
}
