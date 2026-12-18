package com.aistudyplanner.service;

import com.aistudyplanner.model.dto.response.VideoRecommendationDto;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Discovers real YouTube study lectures & tutorials for topics requested in AI Tutor
 * or surfaced in the Study Recommendations Hub, with in-memory TTL caching.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class YouTubeRecommendationService {

    private final ObjectMapper objectMapper;

    private static final Duration CACHE_TTL = Duration.ofHours(12);
    private static final Pattern VIDEO_REQUEST_PATTERN = Pattern.compile(
            "(?i)\\b(youtube|video|videos|watch|tutorial|tutorials|lecture|lectures|playlist|visual|recommend|course|explain\\s+visually)\\b"
    );
    private static final Pattern CONVERSATIONAL_PREFIX = Pattern.compile(
            "(?i)^(can you |please |could you )?(recommend|suggest|give|find|show|share)?\\s*(me\\s+)?(some\\s+)?(youtube\\s+)?(videos?|lectures?|tutorials?|playlists?)?\\s*(for|on|about|to understand|explaining)?\\s*"
    );

    private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private final Map<String, CacheEntry> cache = new ConcurrentHashMap<>();

    private record CacheEntry(List<VideoRecommendationDto> videos, Instant expiresAt) {}

    /**
     * Determines whether an AI Tutor turn should attach curated YouTube lecture cards.
     */
    public boolean shouldRecommendVideos(String message, Boolean explicitIncludeVideos) {
        if (Boolean.FALSE.equals(explicitIncludeVideos)) {
            return false;
        }
        if (Boolean.TRUE.equals(explicitIncludeVideos)) {
            return true;
        }
        if (message == null || message.isBlank()) {
            return false;
        }
        return VIDEO_REQUEST_PATTERN.matcher(message).find();
    }

    /**
     * Builds a focused academic search query from a user prompt and optional subject context.
     */
    public String extractSearchQuery(String userMessage, String subjectHint) {
        String raw = userMessage == null ? "" : userMessage.trim();
        raw = CONVERSATIONAL_PREFIX.matcher(raw).replaceFirst("").trim();
        raw = raw.replaceAll("[?!.]+$", "").trim();
        if (raw.length() > 90) {
            raw = raw.substring(0, 90).trim();
        }
        if (raw.isBlank() && subjectHint != null && !subjectHint.isBlank()) {
            raw = subjectHint.trim();
        } else if (subjectHint != null && !subjectHint.isBlank()
                && !raw.toLowerCase(Locale.ROOT).contains(subjectHint.toLowerCase(Locale.ROOT))) {
            raw = raw + " " + subjectHint.trim();
        }
        if (raw.isBlank()) {
            return "computer science study lecture";
        }
        if (!raw.toLowerCase(Locale.ROOT).contains("lecture")
                && !raw.toLowerCase(Locale.ROOT).contains("tutorial")
                && !raw.toLowerCase(Locale.ROOT).contains("explained")) {
            raw = raw + " explained lecture";
        }
        return raw;
    }

    /**
     * Search YouTube for relevant study videos with graceful offline fallback.
     */
    public List<VideoRecommendationDto> searchVideos(
            String query,
            String subjectName,
            String topic,
            String reason,
            int maxResults) {
        String cleanQuery = query == null || query.isBlank() ? "study skills lecture" : query.trim();
        int limit = Math.max(1, Math.min(8, maxResults));
        String cacheKey = (cleanQuery.toLowerCase(Locale.ROOT) + "|" + limit);

        CacheEntry cached = cache.get(cacheKey);
        if (cached != null && cached.expiresAt().isAfter(Instant.now())) {
            return enrichContext(cached.videos(), subjectName, topic, reason);
        }

        List<VideoRecommendationDto> fetched = fetchFromYouTubeSearch(cleanQuery, limit);
        if (fetched.isEmpty()) {
            fetched = buildSearchFallback(cleanQuery, subjectName, topic, reason);
        } else {
            cache.put(cacheKey, new CacheEntry(fetched, Instant.now().plus(CACHE_TTL)));
        }
        return enrichContext(fetched, subjectName, topic, reason);
    }

    private List<VideoRecommendationDto> enrichContext(
            List<VideoRecommendationDto> source,
            String subjectName,
            String topic,
            String reason) {
        List<VideoRecommendationDto> out = new ArrayList<>(source.size());
        for (VideoRecommendationDto v : source) {
            out.add(VideoRecommendationDto.builder()
                    .videoId(v.getVideoId())
                    .title(v.getTitle())
                    .channelName(v.getChannelName())
                    .duration(v.getDuration())
                    .thumbnailUrl(v.getThumbnailUrl())
                    .watchUrl(v.getWatchUrl())
                    .embedUrl(v.getEmbedUrl())
                    .subjectName(subjectName != null ? subjectName : v.getSubjectName())
                    .topic(topic != null ? topic : v.getTopic())
                    .reason(reason != null ? reason : v.getReason())
                    .build());
        }
        return out;
    }

    private List<VideoRecommendationDto> fetchFromYouTubeSearch(String query, int limit) {
        try {
            String encoded = URLEncoder.encode(query, StandardCharsets.UTF_8);
            URI uri = URI.create("https://www.youtube.com/results?search_query=" + encoded);
            HttpRequest request = HttpRequest.newBuilder(uri)
                    .timeout(Duration.ofSeconds(6))
                    .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                    .header("Accept-Language", "en-US,en;q=0.9")
                    .GET()
                    .build();

            HttpResponse<String> response = HTTP_CLIENT.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300 || response.body() == null) {
                return Collections.emptyList();
            }

            String jsonBlob = extractYtInitialDataJson(response.body());
            if (jsonBlob == null) {
                return Collections.emptyList();
            }

            JsonNode root = objectMapper.readTree(jsonBlob);
            List<VideoRecommendationDto> results = new ArrayList<>();
            Set<String> seenIds = new HashSet<>();
            collectVideoRenderers(root, results, seenIds, limit);
            return results;
        } catch (Exception e) {
            log.warn("YouTube live search lookup unavailable for '{}': {}", query, e.getMessage());
            return Collections.emptyList();
        }
    }

    String extractYtInitialDataJson(String html) {
        String marker = "var ytInitialData = ";
        int start = html.indexOf(marker);
        if (start < 0) {
            marker = "ytInitialData = ";
            start = html.indexOf(marker);
        }
        if (start < 0) {
            return null;
        }
        int jsonStart = html.indexOf('{', start + marker.length());
        if (jsonStart < 0) {
            return null;
        }
        int depth = 0;
        boolean inString = false;
        boolean escaped = false;
        for (int i = jsonStart; i < html.length(); i++) {
            char c = html.charAt(i);
            if (escaped) {
                escaped = false;
                continue;
            }
            if (c == '\\' && inString) {
                escaped = true;
                continue;
            }
            if (c == '"') {
                inString = !inString;
                continue;
            }
            if (!inString) {
                if (c == '{') depth++;
                else if (c == '}') {
                    depth--;
                    if (depth == 0) {
                        return html.substring(jsonStart, i + 1);
                    }
                }
            }
        }
        return null;
    }

    private void collectVideoRenderers(
            JsonNode node,
            List<VideoRecommendationDto> results,
            Set<String> seenIds,
            int limit) {
        if (node == null || results.size() >= limit) {
            return;
        }
        if (node.isObject()) {
            JsonNode vr = node.get("videoRenderer");
            if (vr != null && vr.isObject()) {
                String videoId = textOrNull(vr.get("videoId"));
                String title = readRunsOrSimpleText(vr.get("title"));
                String channel = readRunsOrSimpleText(vr.get("ownerText"));
                if (channel == null) {
                    channel = readRunsOrSimpleText(vr.get("longBylineText"));
                }
                String duration = readRunsOrSimpleText(vr.get("lengthText"));
                // Prefer actual videos with valid 11-char ID and non-live duration when present
                if (videoId != null && videoId.length() == 11 && title != null && seenIds.add(videoId)) {
                    results.add(VideoRecommendationDto.builder()
                            .videoId(videoId)
                            .title(title)
                            .channelName(channel != null ? channel : "YouTube")
                            .duration(duration != null ? duration : "Video")
                            .thumbnailUrl("https://i.ytimg.com/vi/" + videoId + "/hqdefault.jpg")
                            .watchUrl("https://www.youtube.com/watch?v=" + videoId)
                            .embedUrl("https://www.youtube.com/embed/" + videoId)
                            .build());
                }
                if (results.size() >= limit) {
                    return;
                }
            }
            Iterator<JsonNode> elements = node.elements();
            while (elements.hasNext() && results.size() < limit) {
                collectVideoRenderers(elements.next(), results, seenIds, limit);
            }
        } else if (node.isArray()) {
            for (JsonNode child : node) {
                if (results.size() >= limit) break;
                collectVideoRenderers(child, results, seenIds, limit);
            }
        }
    }

    private String readRunsOrSimpleText(JsonNode node) {
        if (node == null || node.isNull()) return null;
        String simple = textOrNull(node.get("simpleText"));
        if (simple != null) return simple;
        JsonNode runs = node.get("runs");
        if (runs != null && runs.isArray()) {
            StringBuilder sb = new StringBuilder();
            for (JsonNode r : runs) {
                String t = textOrNull(r.get("text"));
                if (t != null) sb.append(t);
            }
            String joined = sb.toString().trim();
            return joined.isEmpty() ? null : joined;
        }
        return null;
    }

    private String textOrNull(JsonNode node) {
        if (node == null || !node.isTextual()) return null;
        String s = node.asText("").trim();
        return s.isEmpty() ? null : s;
    }

    private List<VideoRecommendationDto> buildSearchFallback(
            String query,
            String subjectName,
            String topic,
            String reason) {
        String encoded = URLEncoder.encode(query, StandardCharsets.UTF_8);
        return List.of(
                VideoRecommendationDto.builder()
                        .videoId(null)
                        .title("YouTube Study Lectures: " + query)
                        .channelName("YouTube Search")
                        .duration("Playlist / Lectures")
                        .thumbnailUrl(null)
                        .watchUrl("https://www.youtube.com/results?search_query=" + encoded)
                        .embedUrl(null)
                        .subjectName(subjectName)
                        .topic(topic)
                        .reason(reason != null ? reason : "Curated lecture search for " + query)
                        .build()
        );
    }
}
