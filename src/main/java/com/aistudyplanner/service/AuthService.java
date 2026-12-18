package com.aistudyplanner.service;

import com.aistudyplanner.model.dto.request.LoginRequest;
import com.aistudyplanner.model.dto.response.AuthResponse;
import com.aistudyplanner.model.entity.Student;
import com.aistudyplanner.repository.StudentRepository;
import com.aistudyplanner.security.JwtTokenProvider;
import com.aistudyplanner.exception.FirebaseTokenException;
import com.aistudyplanner.exception.UnauthorizedException;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseAuthException;
import com.google.firebase.auth.FirebaseToken;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.concurrent.ConcurrentHashMap;

@Service
@RequiredArgsConstructor
@Slf4j
public class AuthService {

    private final StudentRepository studentRepository;
    private final JwtTokenProvider jwtTokenProvider;
    private final FirebaseAuth firebaseAuth;

    @Autowired(required = false)
    private PlatformTransactionManager transactionManager;

    private final ConcurrentHashMap<String, Object> uidLoginLocks = new ConcurrentHashMap<>();

    public AuthResponse login(LoginRequest request) {
        FirebaseToken firebaseToken;
        try {
            firebaseToken = firebaseAuth.verifyIdToken(request.getFirebaseToken());
        } catch (FirebaseAuthException e) {
            log.error("Firebase token verification failed", e);
            throw new FirebaseTokenException("Invalid Firebase token");
        }

        String uid = firebaseToken.getUid();
        Object lock = uidLoginLocks.computeIfAbsent(uid, k -> new Object());
        synchronized (lock) {
            try {
                try {
                    return executeLoginInTransaction(firebaseToken);
                } catch (DataIntegrityViolationException raceEx) {
                    log.warn("Concurrent login detected for uid {}, retrying lookup", uid);
                    return executeLoginInTransaction(firebaseToken);
                }
            } finally {
                uidLoginLocks.remove(uid, lock);
            }
        }
    }

    private AuthResponse executeLoginInTransaction(FirebaseToken firebaseToken) {
        if (transactionManager == null) {
            return upsertStudentAndBuildResponse(firebaseToken);
        }
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return template.execute(status -> upsertStudentAndBuildResponse(firebaseToken));
    }

    private AuthResponse upsertStudentAndBuildResponse(FirebaseToken firebaseToken) {
        String uid = firebaseToken.getUid();
        String phoneNumber = (String) firebaseToken.getClaims().get("phone_number");

        boolean isNewUser = false;
        Student student = studentRepository.findByFirebaseUid(uid).orElse(null);

        if (student == null) {
            isNewUser = true;
            if (phoneNumber != null) {
                phoneNumber = phoneNumber.trim();
                if (phoneNumber.isEmpty() || studentRepository.findByPhoneNumber(phoneNumber).isPresent()) {
                    phoneNumber = null;
                }
            }
            student = Student.builder()
                    .firebaseUid(uid)
                    .phoneNumber(phoneNumber)
                    .email(firebaseToken.getEmail())
                    .fullName(firebaseToken.getName())
                    .profilePictureUrl(firebaseToken.getPicture())
                    .build();
        } else {
            if (student.getProfilePictureUrl() == null && firebaseToken.getPicture() != null && !firebaseToken.getPicture().trim().isEmpty()) {
                student.setProfilePictureUrl(firebaseToken.getPicture().trim());
            }
        }
        StudyActivity.record(student, StudyActivity.today());
        student = studentRepository.save(student);

        String token = jwtTokenProvider.generateToken(student.getId(), uid);

        return AuthResponse.builder()
                .token(token)
                .student(StudentMapper.toStudentResponse(student))
                .isNewUser(isNewUser)
                .build();
    }

    @Transactional
    public AuthResponse refreshToken(String firebaseTokenStr) {
        try {
            FirebaseToken firebaseToken = firebaseAuth.verifyIdToken(firebaseTokenStr);
            String uid = firebaseToken.getUid();

            Student student = studentRepository.findByFirebaseUid(uid)
                    .orElseThrow(() -> new UnauthorizedException("No Study Planner account exists for this Firebase user. Please sign in again."));

            StudyActivity.record(student, StudyActivity.today());
            String token = jwtTokenProvider.generateToken(student.getId(), uid);

            return AuthResponse.builder()
                    .token(token)
                    .student(StudentMapper.toStudentResponse(student))
                    .isNewUser(false)
                    .build();
        } catch (FirebaseAuthException e) {
            log.error("Firebase token verification failed during refresh", e);
            throw new FirebaseTokenException("Invalid Firebase token");
        }
    }
}
