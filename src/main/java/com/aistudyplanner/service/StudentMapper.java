package com.aistudyplanner.service;

import com.aistudyplanner.model.dto.response.StudentResponse;
import com.aistudyplanner.model.dto.response.SubjectResponse;
import com.aistudyplanner.model.entity.Exam;
import com.aistudyplanner.model.entity.Student;
import com.aistudyplanner.model.entity.Subject;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

@SuppressWarnings("null")
public class StudentMapper {

    public static StudentResponse toStudentResponse(Student student) {
        if (student == null) return null;
        return StudentResponse.builder()
                .id(student.getId())
                .firebaseUid(student.getFirebaseUid())
                .fullName(student.getFullName())
                .email(student.getEmail())
                .phoneNumber(student.getPhoneNumber())
                .collegeName(student.getCollegeName())
                .semester(student.getSemester())
                .department(student.getDepartment())
                .isPremium(student.getIsPremium())
                .studyStreak(student.getStudyStreak())
                .availableHoursPerDay(student.getAvailableHoursPerDay())
                .preferredStudyTime(student.getPreferredStudyTime())
                .profilePictureUrl(student.getProfilePictureUrl())
                .emailNotifications(student.getEmailNotifications())
                .pushNotifications(student.getPushNotifications())
                .build();
    }

    public static SubjectResponse toSubjectResponse(Subject subject) {
        if (subject == null) return null;
        
        LocalDate nextExamDate = null;
        Long daysUntilExam = null;
        LocalDate lastExamDate = null;
        int totalExams = 0;
        int completedExams = 0;
        boolean isCompleted = false;
        
        LocalDate today = LocalDate.now();
        try {
            if (subject.getExams() != null && !subject.getExams().isEmpty()) {
                java.util.List<Exam> examsList = subject.getExams();
                totalExams = examsList.size();
                
                // Find the nearest upcoming/today exam for this subject (examDate >= today and not completed)
                java.util.List<Exam> upcomingExams = examsList.stream()
                        .filter(exam -> exam != null 
                                && exam.getExamDate() != null 
                                && !Boolean.TRUE.equals(exam.getIsCompleted())
                                && !exam.getExamDate().isBefore(today))
                        .collect(java.util.stream.Collectors.toList());

                if (!upcomingExams.isEmpty()) {
                    nextExamDate = upcomingExams.stream()
                            .map(Exam::getExamDate)
                            .min(LocalDate::compareTo)
                            .orElse(null);
                    
                    if (nextExamDate != null) {
                        daysUntilExam = ChronoUnit.DAYS.between(today, nextExamDate);
                    }
                }

                // Completed or elapsed exams
                java.util.List<Exam> pastOrCompletedExams = examsList.stream()
                        .filter(exam -> exam != null 
                                && exam.getExamDate() != null 
                                && (Boolean.TRUE.equals(exam.getIsCompleted()) || exam.getExamDate().isBefore(today)))
                        .collect(java.util.stream.Collectors.toList());
                completedExams = pastOrCompletedExams.size();

                lastExamDate = pastOrCompletedExams.stream()
                        .map(Exam::getExamDate)
                        .max(LocalDate::compareTo)
                        .orElse(null);

                // If subject has exams and all of them are finished/past, subject is completed
                if (totalExams > 0 && upcomingExams.isEmpty()) {
                    isCompleted = true;
                }
            }
        } catch (Exception ignored) {
            // Defensive: if lazy collection cannot be initialized outside open session
        }
        
        return SubjectResponse.builder()
                .id(subject.getId())
                .subjectName(subject.getSubjectName())
                .subjectCode(subject.getSubjectCode())
                .credits(subject.getCredits())
                .difficultyLevel(subject.getDifficultyLevel())
                .semester(subject.getSemester())
                .color(subject.getColor())
                .targetHours(subject.getTargetHours())
                .syllabus(subject.getSyllabus())
                .nextExamDate(nextExamDate)
                .daysUntilExam(daysUntilExam)
                .lastExamDate(lastExamDate)
                .totalExams(totalExams)
                .completedExams(completedExams)
                .isCompleted(isCompleted)
                .build();
    }

    public static SubjectResponse toSubjectResponseWithAvg(Subject subject, double avgPercentage) {
        SubjectResponse response = toSubjectResponse(subject);
        if (response != null) {
            response.setAveragePercentage(avgPercentage);
        }
        return response;
    }
}
