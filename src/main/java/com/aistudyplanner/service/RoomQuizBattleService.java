package com.aistudyplanner.service;

import com.aistudyplanner.exception.ResourceNotFoundException;
import com.aistudyplanner.model.dto.request.GenerateMaterialQuizRequest;
import com.aistudyplanner.model.dto.response.MaterialQuizResponse;
import com.aistudyplanner.model.dto.response.QuizQuestion;
import com.aistudyplanner.model.dto.response.RoomQuizBattleResponse;
import com.aistudyplanner.model.dto.response.RoomQuizBattleResponse.LeaderboardEntry;
import com.aistudyplanner.model.entity.*;
import com.aistudyplanner.repository.*;
import com.aistudyplanner.service.ai.AiCompletion;
import com.aistudyplanner.service.ai.AiProviderGateway;
import com.aistudyplanner.service.ai.AiRequest;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.*;

@Service
@RequiredArgsConstructor
@Slf4j
public class RoomQuizBattleService {

    private final StudyRoomRepository studyRoomRepository;
    private final StudyRoomParticipantRepository participantRepository;
    private final StudyRoomMessageRepository messageRepository;
    private final StudyRoomQuizBattleRepository battleRepository;
    private final StudyRoomQuizScoreRepository scoreRepository;
    private final StudentRepository studentRepository;
    private final MaterialQuizService materialQuizService;
    private final AiProviderGateway aiProviderGateway;
    private final ObjectMapper objectMapper;

    @Transactional
    public RoomQuizBattleResponse launchBattle(
            UUID studentId,
            String roomCode,
            UUID materialId,
            String customTopic) {
        Student starter = studentRepository.findById(studentId)
                .orElseThrow(() -> new ResourceNotFoundException("Student not found"));
        StudyRoom room = requireMembership(roomCode, studentId);

        String topic = customTopic != null && !customTopic.isBlank()
                ? customTopic.trim()
                : (room.getTopic() != null && !room.getTopic().isBlank() ? room.getTopic() : room.getSubjectName());
        if (topic == null || topic.isBlank()) {
            topic = "Collaborative Study Challenge";
        }

        List<QuizQuestion> questions;
        if (materialId != null) {
            MaterialQuizResponse matQuiz = materialQuizService.generateQuiz(
                    studentId,
                    materialId,
                    GenerateMaterialQuizRequest.builder()
                            .questionCount(5)
                            .difficulty("MEDIUM")
                            .focusTopic(topic)
                            .forceRegenerate(true)
                            .build()
            );
            questions = matQuiz.getQuestions() != null ? matQuiz.getQuestions().stream().limit(5).toList() : List.of();
        } else {
            questions = generateTopicBattleQuestions(room.getSubjectName(), topic);
        }

        String questionsJson;
        try {
            questionsJson = objectMapper.writeValueAsString(questions);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to serialize quiz battle questions", e);
        }

        String starterName = starter.getFullName() != null && !starter.getFullName().isBlank()
                ? starter.getFullName() : "Member";

        StudyRoomQuizBattle battle = StudyRoomQuizBattle.builder()
                .room(room)
                .startedBy(starter)
                .startedByName(starterName)
                .materialId(materialId)
                .topic(topic.length() > 250 ? topic.substring(0, 250) : topic)
                .questionsJson(questionsJson)
                .totalQuestions(questions.size())
                .status("ACTIVE")
                .expiresAt(OffsetDateTime.now().plusHours(2))
                .build();

        StudyRoomQuizBattle saved = battleRepository.save(battle);

        // Broadcast room announcement
        StudyRoomMessage announcement = StudyRoomMessage.builder()
                .room(room)
                .senderName("Quiz Battle Arena")
                .message(starterName + " launched a synchronized 5-question Quiz Battle on \"" + topic + "\"! Join in the Quiz Battle tab.")
                .isAi(true)
                .build();
        messageRepository.save(announcement);

        return mapBattle(saved, studentId);
    }

    @Transactional(readOnly = true)
    public RoomQuizBattleResponse getLatestBattle(UUID studentId, String roomCode) {
        StudyRoom room = requireMembership(roomCode, studentId);
        return battleRepository.findTopByRoomIdOrderByCreatedAtDesc(room.getId())
                .map(b -> mapBattle(b, studentId))
                .orElse(null);
    }

    @Transactional
    public RoomQuizBattleResponse submitAnswers(
            UUID studentId,
            String roomCode,
            UUID battleId,
            Map<String, Integer> selectedAnswers,
            Integer timeTakenSeconds) {
        Student student = studentRepository.findById(studentId)
                .orElseThrow(() -> new ResourceNotFoundException("Student not found"));
        StudyRoom room = requireMembership(roomCode, studentId);
        StudyRoomQuizBattle battle = battleRepository.findByIdAndRoomId(battleId, room.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Quiz battle not found in this room"));

        List<QuizQuestion> questions = parseQuestions(battle.getQuestionsJson());
        int total = Math.max(1, questions.size());
        Map<String, Integer> answers = selectedAnswers != null ? selectedAnswers : Collections.emptyMap();

        int correctCount = 0;
        for (int i = 0; i < questions.size(); i++) {
            QuizQuestion q = questions.get(i);
            Integer chosen = answers.get(String.valueOf(q.getId()));
            if (chosen == null) chosen = answers.get(String.valueOf(i));
            if (chosen != null && Objects.equals(chosen, q.getCorrectOptionIndex())) {
                correctCount++;
            }
        }
        int scorePercent = (int) Math.round((correctCount * 100.0) / total);
        String studentName = student.getFullName() != null && !student.getFullName().isBlank()
                ? student.getFullName() : "Member";

        StudyRoomQuizScore scoreEntity = scoreRepository.findByBattleIdAndStudentId(battleId, studentId)
                .orElseGet(() -> StudyRoomQuizScore.builder()
                        .battle(battle)
                        .student(student)
                        .build());
        scoreEntity.setStudentName(studentName);
        scoreEntity.setScorePercent(scorePercent);
        scoreEntity.setCorrectCount(correctCount);
        scoreEntity.setTotalQuestions(questions.size());
        scoreEntity.setTimeTakenSeconds(timeTakenSeconds != null ? Math.max(0, timeTakenSeconds) : 0);
        try {
            scoreEntity.setAnswersJson(objectMapper.writeValueAsString(answers));
        } catch (Exception ignored) {
            // non-fatal
        }
        scoreRepository.save(scoreEntity);

        // Announce submission in room chat
        StudyRoomMessage scoreMsg = StudyRoomMessage.builder()
                .room(room)
                .senderName("Quiz Battle Arena")
                .message(studentName + " completed the Quiz Battle with " + scorePercent + "% (" + correctCount + "/" + questions.size() + ")!")
                .isAi(true)
                .build();
        messageRepository.save(scoreMsg);

        return mapBattle(battle, studentId);
    }

    @Transactional
    public void deleteBattle(UUID studentId, String roomCode, UUID battleId) {
        StudyRoom room = requireMembership(roomCode, studentId);
        StudyRoomQuizBattle battle = battleRepository.findByIdAndRoomId(battleId, room.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Quiz Battle not found"));
        boolean isOwner = room.getOwner() != null && room.getOwner().getId().equals(studentId);
        boolean isStarter = battle.getStartedBy() != null && battle.getStartedBy().getId().equals(studentId);
        if (!isOwner && !isStarter) {
            throw new IllegalArgumentException("Only the room host or battle creator can delete this battle.");
        }
        battleRepository.delete(battle);
    }

    private StudyRoom requireMembership(String roomCode, UUID studentId) {
        StudyRoom room = studyRoomRepository.findByRoomCodeIgnoreCase(roomCode)
                .orElseThrow(() -> new ResourceNotFoundException("Study room not found: " + roomCode));
        boolean isOwner = room.getOwner() != null && room.getOwner().getId().equals(studentId);
        boolean isParticipant = participantRepository.findByRoomIdAndStudentId(room.getId(), studentId).isPresent();
        if (!isOwner && !isParticipant) {
            throw new IllegalStateException("Join the study room first to access Quiz Battles.");
        }
        return room;
    }

    private List<QuizQuestion> generateTopicBattleQuestions(String subjectName, String topic) {
        String sub = subjectName != null && !subjectName.isBlank() ? subjectName : "Academic Study";
        try {
            String prompt = String.format("""
                    Create a fast-paced 5-question multiple-choice quiz battle for a group study room.
                    Subject: %s
                    Topic: %s

                    Return ONLY valid JSON:
                    {
                      "questions": [
                        {
                          "id": 1,
                          "question": "Clear question text?",
                          "options": ["Option A", "Option B", "Option C", "Option D"],
                          "correctOptionIndex": 0,
                          "explanation": "Concise 1-sentence explanation."
                        }
                      ]
                    }
                    Exactly 5 questions, 4 options each.
                    """, sub, topic);
            AiCompletion completion = aiProviderGateway.complete(new AiRequest(prompt, 0.3, 1800, "room_quiz_battle"));
            List<QuizQuestion> parsed = materialQuizService.parseQuestionsFromAiOutput(completion != null ? completion.text() : null);
            if (!parsed.isEmpty()) {
                return parsed.stream().limit(5).toList();
            }
        } catch (Exception e) {
            log.warn("AI topic battle generation unavailable for '{}': {}", topic, e.getMessage());
        }

        List<QuizQuestion> fallback = new ArrayList<>();
        String[] angles = {"core principle", "key complexity or constraint", "practical exam use case", "common misconception to avoid", "rapid verification check"};
        for (int i = 0; i < 5; i++) {
            int correctIdx = i % 4;
            List<String> opts = new ArrayList<>(Arrays.asList(
                    "Rely solely on memorization without testing " + topic,
                    "Skip foundational definitions in " + sub,
                    "Assume every problem ignores edge constraints",
                    "Apply the core " + angles[i] + " of " + topic + " systematically"
            ));
            String ans = opts.remove(3);
            opts.add(correctIdx, ans);
            fallback.add(QuizQuestion.builder()
                    .id(i + 1)
                    .question("Battle Q" + (i + 1) + " (" + sub + "): What best addresses the " + angles[i] + " for " + topic + "?")
                    .options(opts)
                    .correctOptionIndex(correctIdx)
                    .explanation("Focusing on the " + angles[i] + " strengthens exam accuracy on " + topic + ".")
                    .build());
        }
        return fallback;
    }

    private List<QuizQuestion> parseQuestions(String json) {
        if (json == null || json.isBlank()) return Collections.emptyList();
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    private RoomQuizBattleResponse mapBattle(StudyRoomQuizBattle battle, UUID studentId) {
        List<QuizQuestion> questions = parseQuestions(battle.getQuestionsJson());
        List<StudyRoomQuizScore> scores = scoreRepository
                .findAllByBattleIdOrderByScorePercentDescTimeTakenSecondsAsc(battle.getId());

        List<LeaderboardEntry> leaderboard = new ArrayList<>(scores.size());
        Boolean hasSubmitted = false;
        Integer myScore = null;
        for (int i = 0; i < scores.size(); i++) {
            StudyRoomQuizScore s = scores.get(i);
            if (s.getStudent() != null && s.getStudent().getId().equals(studentId)) {
                hasSubmitted = true;
                myScore = s.getScorePercent();
            }
            leaderboard.add(LeaderboardEntry.builder()
                    .rank(i + 1)
                    .studentId(s.getStudent() != null ? s.getStudent().getId() : null)
                    .studentName(s.getStudentName())
                    .scorePercent(s.getScorePercent())
                    .correctCount(s.getCorrectCount())
                    .totalQuestions(s.getTotalQuestions())
                    .timeTakenSeconds(s.getTimeTakenSeconds())
                    .submittedAt(s.getSubmittedAt())
                    .build());
        }

        return RoomQuizBattleResponse.builder()
                .id(battle.getId())
                .roomCode(battle.getRoom() != null ? battle.getRoom().getRoomCode() : null)
                .startedByName(battle.getStartedByName())
                .materialId(battle.getMaterialId())
                .topic(battle.getTopic())
                .totalQuestions(questions.size())
                .status(battle.getStatus())
                .questions(questions)
                .leaderboard(leaderboard)
                .hasSubmitted(hasSubmitted)
                .myScorePercent(myScore)
                .createdAt(battle.getCreatedAt())
                .build();
    }
}
