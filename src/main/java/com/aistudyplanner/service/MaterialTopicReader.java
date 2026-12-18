package com.aistudyplanner.service;

import com.aistudyplanner.model.entity.Material;
import com.aistudyplanner.repository.MaterialRepository;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.UUID;

/**
 * Reads the topics that the NLP / document-intelligence pipeline extracted from a student's uploaded
 * material and turns them into the exact session labels used on timetable slots.
 *
 * <p>This exists as one shared component (rather than a copy in each service) because both the
 * initial generator and the adaptive re-planner must produce <em>byte-identical</em> labels: adaptive
 * planning decides "already covered" by comparing a candidate topic against the topics on completed
 * slots, so any drift in formatting between the two paths would silently re-teach finished topics.</p>
 *
 * <p>It never invents topics. When a subject has no processed material the topic list is empty and
 * the caller is expected to fall back to a subject-specific label of its own.</p>
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class MaterialTopicReader {

    /** Slot topics are persisted in a 200-char column. */
    private static final int MAX_TOPIC_LENGTH = 200;

    private final MaterialRepository materialRepository;
    private final ObjectMapper objectMapper;

    /**
     * Canonical structured representation of an extracted topic tied to its source material.
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class CanonicalTopic {
        private String topicName;
        private String chapter;
        private String fullLabel;
        private String canonicalKey;
        private UUID materialId;
        private String materialTitle;
        private Integer pageNumber;
        private String pageRange;
        private String sourcePage;
        private Integer difficultyScore;
        private String difficulty;
        private List<String> keywords;
        private List<String> whatToStudy;
    }

    /**
     * Build the canonical deduplicated topic inventory for a given subject from all of the student's
     * processed study materials for that subject. Document progression order is strictly preserved.
     */
    public List<CanonicalTopic> canonicalTopicInventory(UUID studentId, UUID subjectId) {
        List<Material> materials = (studentId != null && subjectId != null)
                ? materialRepository.findAllByStudentIdAndSubjectId(studentId, subjectId)
                : Collections.emptyList();
        if (materials == null || materials.isEmpty()) {
            return Collections.emptyList();
        }

        Map<String, CanonicalTopic> seenTopics = new LinkedHashMap<>();

        for (Material material : materials) {
            String topicsJson = material.getExtractedTopics();
            if (topicsJson == null || topicsJson.isBlank() || topicsJson.equals("[]")) {
                continue;
            }

            // Also load chapters to resolve chapter page numbers if needed
            Map<String, Integer> chapterPageMap = new HashMap<>();
            String chaptersJson = material.getExtractedChapters();
            if (chaptersJson != null && !chaptersJson.isBlank() && !chaptersJson.equals("[]")) {
                try {
                    List<Map<String, Object>> parsedChapters = objectMapper.readValue(
                            chaptersJson, new TypeReference<List<Map<String, Object>>>() {});
                    for (Map<String, Object> ch : parsedChapters) {
                        String title = ch.get("title") instanceof String ? ((String) ch.get("title")).trim() : "";
                        Object pNumObj = ch.get("pageNumber");
                        if (!title.isEmpty() && pNumObj instanceof Number) {
                            chapterPageMap.put(title.toLowerCase(Locale.ROOT), ((Number) pNumObj).intValue());
                        }
                    }
                } catch (Exception ignored) {}
            }

            try {
                List<Map<String, Object>> parsed = objectMapper.readValue(
                        topicsJson, new TypeReference<List<Map<String, Object>>>() {});

                for (Map<String, Object> t : parsed) {
                    String rawName = t.get("name") instanceof String ? ((String) t.get("name")).trim() : null;
                    if (rawName == null || rawName.isBlank()) continue;
                    String rawChapter = t.get("chapter") instanceof String ? ((String) t.get("chapter")).trim() : null;

                    String name = normalizeTopicName(rawName);
                    String chapter = normalizeChapterName(rawChapter, name);

                    String fullLabel;
                    if (chapter != null && !chapter.isBlank()
                            && !chapter.equalsIgnoreCase(name) && !chapter.equalsIgnoreCase("General")) {
                        fullLabel = chapter + " - " + name;
                    } else {
                        fullLabel = name;
                    }
                    fullLabel = truncate(fullLabel);

                    String key = canonicalTopicKey(fullLabel);
                    if (key.isEmpty()) {
                        key = canonicalTopicKey(name);
                    }

                    String materialTitle = material.getTitle() != null && !material.getTitle().isBlank()
                            ? material.getTitle()
                            : material.getFileName();

                    // Parse page number / page range
                    Integer pageNum = null;
                    Object pObj = t.get("pageNumber");
                    if (pObj instanceof Number) {
                        pageNum = ((Number) pObj).intValue();
                    } else if (pObj instanceof String) {
                        try { pageNum = Integer.parseInt((String) pObj); } catch (Exception ignored) {}
                    }
                    if (pageNum == null && chapter != null) {
                        pageNum = chapterPageMap.get(chapter.toLowerCase(Locale.ROOT));
                    }

                    String pageRange = t.get("pageRange") instanceof String ? ((String) t.get("pageRange")).trim() : null;
                    String sourcePage;
                    if (pageRange != null && !pageRange.isBlank()) {
                        sourcePage = pageRange;
                    } else if (pageNum != null && pageNum > 0) {
                        sourcePage = "Page " + pageNum;
                    } else if (chapter != null && !chapter.isBlank() && !chapter.equalsIgnoreCase("General")) {
                        sourcePage = chapter;
                    } else {
                        sourcePage = "Page 1";
                    }

                    List<String> studyPoints = buildWhatToStudyPoints(t, material, chapter, name);
                    String diff = material.getOverallDifficulty() != null ? material.getOverallDifficulty() : "MEDIUM";
                    Integer diffScore = material.getDifficultyScore() != null ? material.getDifficultyScore() : 50;

                    Object kwObj = t.get("keywords");
                    List<String> keywords = new ArrayList<>();
                    if (kwObj instanceof List) {
                        for (Object k : (List<?>) kwObj) {
                            if (k != null) keywords.add(k.toString());
                        }
                    }

                    if (!seenTopics.containsKey(key)) {
                        CanonicalTopic canonical = CanonicalTopic.builder()
                                .topicName(name)
                                .chapter(chapter != null && !chapter.isBlank() ? chapter : "General")
                                .fullLabel(fullLabel)
                                .canonicalKey(key)
                                .materialId(material.getId())
                                .materialTitle(materialTitle)
                                .pageNumber(pageNum)
                                .pageRange(pageRange)
                                .sourcePage(sourcePage)
                                .difficulty(diff)
                                .difficultyScore(diffScore)
                                .keywords(keywords)
                                .whatToStudy(studyPoints)
                                .build();
                        seenTopics.put(key, canonical);
                    } else {
                        // Merge richer study points, keywords, or page info into existing entry
                        CanonicalTopic existing = seenTopics.get(key);
                        if ((existing.getWhatToStudy() == null || existing.getWhatToStudy().isEmpty()) && !studyPoints.isEmpty()) {
                            existing.setWhatToStudy(studyPoints);
                        }
                        if ((existing.getKeywords() == null || existing.getKeywords().isEmpty()) && !keywords.isEmpty()) {
                            existing.setKeywords(keywords);
                        }
                        if (existing.getPageNumber() == null && pageNum != null) {
                            existing.setPageNumber(pageNum);
                            existing.setSourcePage(sourcePage);
                        }
                    }
                }
            } catch (Exception e) {
                log.debug("Could not parse extractedTopics JSON for material {}: {}",
                        material.getId(), e.getMessage());
            }
        }

        return new ArrayList<>(seenTopics.values());
    }

    /**
     * A subject's extracted material topics in natural document order (chapter/topic sequence
     * preserved), formatted as {@code "Chapter - Topic"} or just the topic name.
     *
     * @return an empty list when the subject has no processed material
     */
    public List<String> orderedTopics(UUID studentId, UUID subjectId) {
        return distinctOrderedTopics(studentId, subjectId);
    }

    /**
     * Distinct topics in document order with duplicates removed.
     */
    public List<String> distinctOrderedTopics(UUID studentId, UUID subjectId) {
        List<CanonicalTopic> inventory = canonicalTopicInventory(studentId, subjectId);
        List<String> labels = new ArrayList<>(inventory.size());
        for (CanonicalTopic topic : inventory) {
            labels.add(topic.getFullLabel());
        }
        return labels;
    }

    /** Topic labels for a single material, in document order. Never null. */
    public List<String> topicLabels(Material material) {
        String topicsJson = material != null ? material.getExtractedTopics() : null;
        if (topicsJson == null || topicsJson.isBlank() || topicsJson.equals("[]")) {
            return Collections.emptyList();
        }

        List<String> labels = new ArrayList<>();
        try {
            List<Map<String, Object>> parsed = objectMapper.readValue(
                    topicsJson, new TypeReference<List<Map<String, Object>>>() {});
            for (Map<String, Object> t : parsed) {
                String rawName = t.get("name") instanceof String ? ((String) t.get("name")).trim() : null;
                if (rawName == null || rawName.isBlank()) continue;
                String rawChapter = t.get("chapter") instanceof String ? ((String) t.get("chapter")).trim() : null;

                String name = normalizeTopicName(rawName);
                String chapter = normalizeChapterName(rawChapter, name);

                String label;
                if (chapter != null && !chapter.isBlank()
                        && !chapter.equalsIgnoreCase(name) && !chapter.equalsIgnoreCase("General")) {
                    label = chapter + " - " + name;
                } else {
                    label = name;
                }
                labels.add(truncate(label));
            }
        } catch (Exception e) {
            log.debug("Could not parse extractedTopics JSON for material {}: {}",
                    material.getId(), e.getMessage());
        }
        return labels;
    }

    /**
     * Mean 0–100 difficulty score across a subject's processed material, or empty when the pipeline
     * has not scored anything yet. Used as a real "material difficulty" planning signal.
     */
    public OptionalDouble averageMaterialDifficulty(UUID studentId, UUID subjectId) {
        List<Material> materials = (studentId != null && subjectId != null)
                ? materialRepository.findAllByStudentIdAndSubjectId(studentId, subjectId)
                : Collections.emptyList();
        if (materials == null || materials.isEmpty()) {
            return OptionalDouble.empty();
        }
        return materials.stream()
                .filter(m -> m.getDifficultyScore() != null)
                .mapToDouble(m -> m.getDifficultyScore().doubleValue())
                .average();
    }

    /**
     * Rich metadata describing a study session topic, its source material, chapter, and what to study.
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class TopicDetail {
        private String topic;
        private String chapter;
        private UUID materialId;
        private String materialTitle;
        private Integer pageNumber;
        private String pageRange;
        private String sourcePage;
        private String phase;
        private List<String> whatToStudy;
        private String difficulty;
        private Integer difficultyScore;
    }

    /**
     * Resolves rich metadata for a given topic: source material, chapter, difficulty, and actionable
     * what-to-study bullet points from the processed document intelligence data.
     */
    public TopicDetail resolveTopicDetail(UUID studentId, UUID subjectId, String topicLabel, String subjectName) {
        String canonicalKey = canonicalTopicKey(topicLabel);
        List<CanonicalTopic> inventory = (studentId != null && subjectId != null)
                ? canonicalTopicInventory(studentId, subjectId)
                : Collections.emptyList();

        String phase = "LEARN";
        if (topicLabel != null) {
            String trimmed = topicLabel.trim();
            if (trimmed.startsWith("Final revision:") || trimmed.startsWith("Final preparation:")) {
                phase = "FINAL_PREP";
            } else if (trimmed.startsWith("Revision:") || trimmed.startsWith("Recap:")) {
                phase = "REVISE";
            } else if (trimmed.startsWith("Practice:")) {
                phase = "PRACTICE";
            } else if (trimmed.startsWith("Weak-area drill:") || trimmed.startsWith("Exam drill:")) {
                phase = "DRILL";
            }
        }

        if (!inventory.isEmpty()) {
            for (CanonicalTopic item : inventory) {
                if (item.getCanonicalKey().equals(canonicalKey)
                        || canonicalTopicKey(item.getFullLabel()).equals(canonicalKey)
                        || canonicalTopicKey(item.getTopicName()).equals(canonicalKey)) {
                    return TopicDetail.builder()
                            .topic(item.getFullLabel().isBlank() ? topicLabel : item.getFullLabel())
                            .chapter(item.getChapter())
                            .materialId(item.getMaterialId())
                            .materialTitle(item.getMaterialTitle())
                            .pageNumber(item.getPageNumber())
                            .pageRange(item.getPageRange())
                            .sourcePage(item.getSourcePage())
                            .phase(phase)
                            .whatToStudy(item.getWhatToStudy())
                            .difficulty(item.getDifficulty())
                            .difficultyScore(item.getDifficultyScore())
                            .build();
                }
            }

            // If no exact key matched (e.g. revision prefix or custom phrasing), match to primary canonical topic
            CanonicalTopic primary = inventory.get(0);
            return TopicDetail.builder()
                    .topic(topicLabel != null ? topicLabel : primary.getFullLabel())
                    .chapter(extractChapterFromTopic(topicLabel, primary.getChapter()))
                    .materialId(primary.getMaterialId())
                    .materialTitle(primary.getMaterialTitle())
                    .pageNumber(primary.getPageNumber())
                    .pageRange(primary.getPageRange())
                    .sourcePage(primary.getSourcePage())
                    .phase(phase)
                    .whatToStudy(List.of(
                            "• Master core definitions and key theorems from " + primary.getMaterialTitle(),
                            "• Practice step-by-step worked examples and review exercises",
                            "• Self-assess understanding of " + (topicLabel != null ? topicLabel : "assigned topic")
                    ))
                    .difficulty(primary.getDifficulty())
                    .difficultyScore(primary.getDifficultyScore())
                    .build();
        }

        // Check if materials exist but are still processing
        List<Material> materials = (studentId != null && subjectId != null)
                ? materialRepository.findAllByStudentIdAndSubjectId(studentId, subjectId)
                : Collections.emptyList();

        if (materials != null && !materials.isEmpty()) {
            Material firstMat = materials.get(0);
            String title = firstMat.getTitle() != null && !firstMat.getTitle().isBlank()
                    ? firstMat.getTitle() : firstMat.getFileName();
            boolean isPending = firstMat.getProcessingStatus() == com.aistudyplanner.model.ProcessingStatus.PENDING
                    || firstMat.getProcessingStatus() == com.aistudyplanner.model.ProcessingStatus.PROCESSING;

            return TopicDetail.builder()
                    .topic(topicLabel != null ? topicLabel : (subjectName != null ? subjectName : "Study Session"))
                    .chapter(extractChapterFromTopic(topicLabel, "Core Curriculum"))
                    .materialId(firstMat.getId())
                    .materialTitle(title)
                    .pageNumber(1)
                    .pageRange("Page 1")
                    .sourcePage("Page 1")
                    .phase(phase)
                    .whatToStudy(isPending
                            ? List.of(
                                    "• AI document intelligence analysis is currently processing " + title,
                                    "• Review textbook chapter sections while topics are being extracted",
                                    "• Detailed extracted topic breakdown will appear once processing completes"
                            )
                            : List.of(
                                    "• Master core definitions and key theorems from " + title,
                                    "• Practice step-by-step worked examples and review exercises",
                                    "• Self-assess understanding of " + (topicLabel != null ? topicLabel : "assigned topic")
                            ))
                    .difficulty(firstMat.getOverallDifficulty() != null ? firstMat.getOverallDifficulty() : "MEDIUM")
                    .difficultyScore(firstMat.getDifficultyScore() != null ? firstMat.getDifficultyScore() : 50)
                    .build();
        }

        // Fallback when no materials exist for the subject:
        String subName = subjectName != null ? subjectName : "Subject";
        return TopicDetail.builder()
                .topic(topicLabel != null ? topicLabel : subName)
                .chapter(extractChapterFromTopic(topicLabel, "Core Curriculum"))
                .materialId(null)
                .materialTitle(null)
                .pageNumber(null)
                .pageRange(null)
                .sourcePage("Syllabus")
                .phase(phase)
                .whatToStudy(List.of(
                        "• Review standard lecture syllabus and textbook chapters for " + subName,
                        "• Practice standard problems and exam-style questions",
                        "• Upload lecture notes / PDFs in the Materials tab for AI-extracted topic breakdowns"
                ))
                .difficulty("MEDIUM")
                .difficultyScore(50)
                .build();
    }

    public static String normalizeTopicName(String raw) {
        if (raw == null) return "";
        String cleaned = raw.replaceAll("^[0-9\\.\\-\\s]+", "")
                .replaceAll("[\\:\\-\\._]+$", "")
                .replaceAll("\\s+", " ")
                .trim();
        return cleaned.isEmpty() ? raw.trim() : cleaned;
    }

    public static String normalizeChapterName(String rawChapter, String topicName) {
        if (rawChapter == null || rawChapter.isBlank()) return "General";
        String cleaned = rawChapter.replaceAll("\\s+", " ").trim();
        if (cleaned.equalsIgnoreCase(topicName)) {
            return "General";
        }
        return cleaned;
    }

    private String extractChapterFromTopic(String topicLabel, String fallback) {
        if (topicLabel == null || topicLabel.isBlank()) return fallback != null ? fallback : "General";
        if (topicLabel.contains(" - ")) {
            String[] parts = topicLabel.split(" - ", 2);
            String ch = parts[0].replaceAll("^(Final revision|Revision|Practice|Weak-area drill|Exam drill|Recap):\\s*", "").trim();
            return ch.isBlank() ? (fallback != null ? fallback : "General") : ch;
        }
        return fallback != null ? fallback : "Core Curriculum";
    }

    private List<String> buildWhatToStudyPoints(Map<String, Object> topicMap, Material material, String chapter, String topicName) {
        List<String> points = new ArrayList<>();

        // 1. Keywords if present
        Object kwObj = topicMap.get("keywords");
        if (kwObj instanceof List) {
            List<?> kwList = (List<?>) kwObj;
            List<String> kwStrings = new ArrayList<>();
            for (Object k : kwList) {
                if (k != null) kwStrings.add(k.toString());
            }
            if (!kwStrings.isEmpty()) {
                points.add("• Key definitions & terminology: " + String.join(", ", kwStrings));
            }
        }

        // 2. Chapter subtopics from extractedChapters
        String chaptersJson = material.getExtractedChapters();
        if (chaptersJson != null && !chaptersJson.isBlank()) {
            try {
                List<Map<String, Object>> parsedChapters = objectMapper.readValue(
                        chaptersJson, new TypeReference<List<Map<String, Object>>>() {});
                for (Map<String, Object> ch : parsedChapters) {
                    String title = ch.get("title") instanceof String ? ((String) ch.get("title")).trim() : "";
                    if (title.equalsIgnoreCase(chapter)) {
                        Object subObj = ch.get("subtopics");
                        if (subObj instanceof List) {
                            List<?> subList = (List<?>) subObj;
                            List<String> subs = new ArrayList<>();
                            for (Object s : subList) {
                                if (s != null) subs.add(s.toString());
                            }
                            if (!subs.isEmpty()) {
                                points.add("• Chapter subtopics: " + String.join(", ", subs.subList(0, Math.min(subs.size(), 4))));
                            }
                        }
                        String snippet = ch.get("contentSnippet") instanceof String ? ((String) ch.get("contentSnippet")).trim() : "";
                        if (!snippet.isBlank()) {
                            points.add("• Core focus: " + (snippet.length() > 100 ? snippet.substring(0, 97) + "…" : snippet));
                        }
                        break;
                    }
                }
            } catch (Exception ignored) {}
        }

        // 3. Actionable study guidance
        String title = material.getTitle() != null && !material.getTitle().isBlank() ? material.getTitle() : material.getFileName();
        points.add("• Work through practical examples and solved problems from " + title);
        points.add("• Review high-yield formulas and concepts related to " + topicName);

        return points;
    }

    /** Clamp a label to the persisted column width. */
    public static String truncate(String label) {
        if (label == null) return null;
        return label.length() > MAX_TOPIC_LENGTH ? label.substring(0, MAX_TOPIC_LENGTH) : label;
    }

    /**
     * Canonical form of a slot topic for "have I already studied this?" comparisons: the reinforcement
     * prefixes are stripped and case/whitespace normalised, so {@code "Revision: Chapter 2 - A* Search"}
     * and {@code "Chapter 2 - A* Search"} are recognised as the same underlying material.
     */
    public static String canonicalTopicKey(String topic) {
        if (topic == null) return "";
        String value = topic.trim();
        for (String prefix : new String[] {
                "Final revision:", "Final preparation:", "Revision:", "Practice:", "Weak-area drill:",
                "Exam drill:", "Recap:" }) {
            if (value.regionMatches(true, 0, prefix, 0, prefix.length())) {
                value = value.substring(prefix.length()).trim();
                break;
            }
        }
        // Remove "Chapter X - " prefix if present for canonical matching
        value = value.replaceAll("^(Chapter|Unit|Module)\\s*\\d*\\s*[-:]\\s*", "").trim();
        return value.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", " ").replaceAll("\\s+", " ").trim();
    }
}

