package com.aistudyplanner.service;

import com.aistudyplanner.exception.ResourceNotFoundException;
import com.aistudyplanner.model.dto.request.NotificationPreferencesRequest;
import com.aistudyplanner.model.dto.request.SubjectRequest;
import com.aistudyplanner.model.dto.request.UpdateProfileRequest;
import com.aistudyplanner.model.dto.response.StudentResponse;
import com.aistudyplanner.model.dto.response.SubjectResponse;
import com.aistudyplanner.model.entity.Student;
import com.aistudyplanner.model.StudyTimeWindow;
import com.aistudyplanner.model.entity.StudyRoom;
import com.aistudyplanner.model.entity.Subject;
import com.aistudyplanner.repository.StudentRepository;
import com.aistudyplanner.repository.StudyRoomMessageRepository;
import com.aistudyplanner.repository.StudyRoomParticipantRepository;
import com.aistudyplanner.repository.StudyRoomRepository;
import com.aistudyplanner.repository.SubjectRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class StudentService {

    private final StudentRepository studentRepository;
    private final SubjectRepository subjectRepository;

    @Autowired(required = false)
    @Lazy
    private AdaptiveScheduleService adaptiveScheduleService;

    @Autowired(required = false)
    private StudyRoomRepository studyRoomRepository;

    @Autowired(required = false)
    private StudyRoomParticipantRepository studyRoomParticipantRepository;

    @Autowired(required = false)
    private StudyRoomMessageRepository studyRoomMessageRepository;

    @Transactional
    public StudentResponse getProfile(UUID studentId) {
        Student student = studentRepository.findById(studentId)
                .orElseThrow(() -> new ResourceNotFoundException("Student not found"));
        // Restoring a signed-in session goes through /students/me without another Firebase login.
        var today = StudyActivity.today();
        StudyActivity.record(student, today);
        StudentResponse profile = StudentMapper.toStudentResponse(student);
        var days = new java.util.LinkedHashMap<String, Boolean>();
        for (int i = 27; i >= 0; i--) {
            var date = today.minusDays(i);
            days.put(date.toString(), student.getVisitDays().contains(date));
        }
        profile.setRecentVisits(days);
        return profile;
    }

    @Transactional
    public StudentResponse updateProfile(UUID studentId, UpdateProfileRequest request) {
        Student student = studentRepository.findById(studentId)
                .orElseThrow(() -> new ResourceNotFoundException("Student not found"));

        if (request.getFullName() != null) {
            String name = request.getFullName().trim();
            if (!name.isEmpty()) {
                student.setFullName(name);
            }
        }
        if (request.getEmail() != null && !request.getEmail().trim().isEmpty()) {
            student.setEmail(request.getEmail().trim());
        }
        if (request.getCollegeName() != null) {
            String college = request.getCollegeName().trim();
            student.setCollegeName(college.isEmpty() ? null : college);
        }
        if (request.getSemester() != null) {
            student.setSemester(request.getSemester());
        }
        if (request.getDepartment() != null) {
            String dept = request.getDepartment().trim();
            student.setDepartment(dept.isEmpty() ? null : dept);
        }
        if (request.getPhoneNumber() != null) {
            String phone = request.getPhoneNumber().trim();
            if (phone.isEmpty()) {
                student.setPhoneNumber(null);
            } else {
                studentRepository.findByPhoneNumber(phone).ifPresent(existing -> {
                    if (!existing.getId().equals(studentId)) {
                        throw new IllegalArgumentException("Phone number is already associated with another account");
                    }
                });
                student.setPhoneNumber(phone);
            }
        }
        boolean hoursChanged = request.getAvailableHoursPerDay() != null
                && (student.getAvailableHoursPerDay() == null
                    || student.getAvailableHoursPerDay().compareTo(request.getAvailableHoursPerDay()) != 0);
        String nextPrefTime = request.getPreferredStudyTime() != null ? request.getPreferredStudyTime().trim() : null;
        if (nextPrefTime != null && !nextPrefTime.isEmpty() && !StudyTimeWindow.isClock(nextPrefTime)) {
            try {
                StudyTimeWindow.valueOf(nextPrefTime);
            } catch (IllegalArgumentException invalid) {
                throw new IllegalArgumentException("Choose a valid start time in HH:mm format.");
            }
        }
        String start = nextPrefTime == null || nextPrefTime.isEmpty() ? student.getPreferredStudyTime() : nextPrefTime;
        var hours = request.getAvailableHoursPerDay() != null
                ? request.getAvailableHoursPerDay() : student.getAvailableHoursPerDay();
        if (StudyTimeWindow.isClock(start) && (nextPrefTime != null || hoursChanged)) {
            double minutes = hours == null ? 120 : hours.doubleValue() * 60;
            if (minutes < 30 || minutes > StudyTimeWindow.resolve(start).getWindowMinutes() ||
                    (hours != null && hours.stripTrailingZeros().scale() > 1)) {
                throw new IllegalArgumentException("Allow at least 30 minutes and finish by 11:59 PM.");
            }
        }
        boolean timeChanged = nextPrefTime != null && !nextPrefTime.isEmpty()
                && !Objects.equals(student.getPreferredStudyTime(), nextPrefTime);

        if (request.getAvailableHoursPerDay() != null) {
            student.setAvailableHoursPerDay(request.getAvailableHoursPerDay());
        }
        if (nextPrefTime != null && !nextPrefTime.isEmpty()) {
            student.setPreferredStudyTime(nextPrefTime);
        }
        if (request.getProfilePictureUrl() != null && !request.getProfilePictureUrl().trim().isEmpty()) {
            student.setProfilePictureUrl(request.getProfilePictureUrl().trim());
        }

        student = studentRepository.save(student);
        if ((hoursChanged || timeChanged) && adaptiveScheduleService != null) {
            try {
                adaptiveScheduleService.adaptIfActive(studentId, AdaptiveScheduleService.TRIGGER_PREFERENCES_UPDATED);
            } catch (Exception ex) {
                log.debug("Skipped active timetable preference adaptation for student {}: {}", studentId, ex.getMessage());
            }
        }
        return StudentMapper.toStudentResponse(student);
    }

    @Transactional
    public StudentResponse updateNotificationPreferences(UUID studentId, NotificationPreferencesRequest request) {
        Student student = studentRepository.findById(studentId)
                .orElseThrow(() -> new ResourceNotFoundException("Student not found"));

        if (request.getEmailNotifications() != null) {
            student.setEmailNotifications(request.getEmailNotifications());
        }
        if (request.getPushNotifications() != null) {
            student.setPushNotifications(request.getPushNotifications());
        }

        student = studentRepository.save(student);
        return StudentMapper.toStudentResponse(student);
    }

    @Transactional(readOnly = true)
    public List<SubjectResponse> getSubjects(UUID studentId) {
        return subjectRepository.findAllByStudentId(studentId, org.springframework.data.domain.PageRequest.of(0, 50)).stream()
                .map(StudentMapper::toSubjectResponse)
                .collect(Collectors.toList());
    }

    @Transactional
    public SubjectResponse createSubject(UUID studentId, SubjectRequest request) {
        Student student = studentRepository.findById(studentId)
                .orElseThrow(() -> new ResourceNotFoundException("Student not found"));

        if (subjectRepository.findByStudentIdAndSubjectNameIgnoreCase(studentId, request.getSubjectName()).isPresent()) {
            throw new IllegalArgumentException("Subject with this name already exists");
        }

        Subject subject = Subject.builder()
                .student(student)
                .subjectName(request.getSubjectName())
                .subjectCode(request.getSubjectCode())
                .credits(request.getCredits())
                .difficultyLevel(request.getDifficultyLevel() != null ? request.getDifficultyLevel() : 3)
                .semester(request.getSemester())
                .color(request.getColor())
                .targetHours(request.getTargetHours())
                .syllabus(normalizeSyllabus(request.getSyllabus()))
                .build();

        subject = subjectRepository.save(subject);
        return StudentMapper.toSubjectResponse(subject);
    }

    @Transactional
    public SubjectResponse updateSubject(UUID studentId, UUID subjectId, SubjectRequest request) {
        Subject subject = subjectRepository.findById(subjectId)
                .orElseThrow(() -> new ResourceNotFoundException("Subject not found"));

        if (!subject.getStudent().getId().equals(studentId)) {
            throw new IllegalArgumentException("Subject does not belong to student");
        }

        if (request.getSubjectName() != null) subject.setSubjectName(request.getSubjectName());
        if (request.getSubjectCode() != null) subject.setSubjectCode(request.getSubjectCode());
        if (request.getCredits() != null) subject.setCredits(request.getCredits());
        if (request.getDifficultyLevel() != null) subject.setDifficultyLevel(request.getDifficultyLevel());
        if (request.getSemester() != null) subject.setSemester(request.getSemester());
        if (request.getColor() != null) subject.setColor(request.getColor());
        if (Boolean.TRUE.equals(request.getClearTargetHours())) {
            subject.setTargetHours(null);
        } else if (request.getTargetHours() != null) {
            subject.setTargetHours(request.getTargetHours());
        }
        if (request.getSyllabus() != null) {
            subject.setSyllabus(normalizeSyllabus(request.getSyllabus()));
        }

        subject = subjectRepository.save(subject);
        return StudentMapper.toSubjectResponse(subject);
    }

    private static String normalizeSyllabus(String raw) {
        if (raw == null) return null;
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    @Transactional
    public void deleteSubject(UUID studentId, UUID subjectId) {
        Subject subject = subjectRepository.findById(subjectId)
                .orElseThrow(() -> new ResourceNotFoundException("Subject not found"));

        if (!subject.getStudent().getId().equals(studentId)) {
            throw new IllegalArgumentException("Subject does not belong to student");
        }

        // Clear optional FK references on study_rooms first (legacy production schemas may lack ON DELETE SET NULL).
        if (studyRoomRepository != null) {
            studyRoomRepository.clearSubjectById(subjectId);
        }

        // Cascade delete will handle related marks, exams, timetable slots, materials
        // This is safe because of CascadeType.ALL, orphanRemoval=true in Student entity
        subjectRepository.delete(subject);
    }

    @Transactional
    public void deleteAccount(UUID studentId) {
        Student student = studentRepository.findById(studentId)
                .orElseThrow(() -> new ResourceNotFoundException("Student not found"));
        // Detach/delete study room rows explicitly before deleting student, since legacy production
        // constraints on study_room_* tables were created without ON DELETE CASCADE/SET NULL.
        if (studyRoomMessageRepository != null) {
            studyRoomMessageRepository.clearSenderByStudentId(studentId);
        }
        if (studyRoomParticipantRepository != null) {
            studyRoomParticipantRepository.deleteByStudentId(studentId);
        }
        if (studyRoomRepository != null) {
            List<UUID> ownedRoomIds = studyRoomRepository.findIdsByOwnerId(studentId);
            if (!ownedRoomIds.isEmpty()) {
                if (studyRoomMessageRepository != null) {
                    studyRoomMessageRepository.deleteByRoomIds(ownedRoomIds);
                }
                if (studyRoomParticipantRepository != null) {
                    studyRoomParticipantRepository.deleteByRoomIds(ownedRoomIds);
                }
                studyRoomRepository.deleteByOwnerId(studentId);
            }
        }
        studentRepository.delete(student);
    }
}

