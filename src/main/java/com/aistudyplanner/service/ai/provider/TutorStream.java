package com.aistudyplanner.service.ai.provider;

import com.aistudyplanner.service.ai.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.*;
import org.springframework.http.*;
import org.springframework.web.client.*;

/** Read public answer deltas only. Do not include reasoning, tool calls or raw error bodies. */
final class TutorStream {
    private TutorStream() {}

    static String send(RestTemplate client, String url, HttpHeaders headers, Map<String,Object> body,
            ObjectMapper json, String provider, Consumer<String> tokens, Function<String,String> readJson) {
        body.put("stream", true);
        headers.setAccept(List.of(MediaType.TEXT_EVENT_STREAM, MediaType.APPLICATION_JSON));
        try {
            return client.execute(url, HttpMethod.POST, out -> {
                out.getHeaders().putAll(headers);
                out.getBody().write(json.writeValueAsBytes(body));
            }, response -> {
                var type = response.getHeaders().getContentType();
                if (type != null && MediaType.APPLICATION_JSON.isCompatibleWith(type)) {
                    return readJson.apply(new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8));
                }
                return read(response.getBody(), json, provider, tokens);
            });
        } catch (HttpStatusCodeException ex) {
            int status = ex.getStatusCode().value();
            throw new AiProviderCallException(provider, status == 429 ? AiFailureKind.RATE_LIMITED :
                    status >= 500 ? AiFailureKind.SERVER_ERROR : AiFailureKind.CLIENT_ERROR,
                    status, "Tutor stream unavailable", ex);
        } catch (RestClientException ex) {
            throw new AiProviderCallException(provider, AiFailureKind.NETWORK, "Tutor connection failed", ex);
        }
    }

    static String read(InputStream input, ObjectMapper json, String provider, Consumer<String> tokens)
            throws IOException {
        var text = new StringBuilder();
        var lines = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8));
        boolean done = false;
        for (String line; (line = lines.readLine()) != null;) {
            if (!line.startsWith("data:")) continue;
            var data = line.substring(5).trim();
            if (data.isEmpty()) continue;
            if ("[DONE]".equals(data)) { done = true; break; }
            var event = json.readTree(data);
            var kind = event.path("type").asText();
            if ("error".equals(kind) || event.hasNonNull("error")) break;
            if ("message_stop".equals(kind)) { done = true; break; }
            var delta = event.path("delta");
            String part = "content_block_delta".equals(kind) && "text_delta".equals(delta.path("type").asText())
                    ? delta.path("text").asText("") : event.at("/choices/0/delta/content").asText("");
            if (!part.isEmpty()) {
                text.append(part);
                tokens.accept(part);
            }
        }
        if (!done || text.toString().isBlank()) {
            throw new AiProviderCallException(provider, AiFailureKind.MALFORMED_RESPONSE, "Incomplete tutor stream");
        }
        return text.toString();
    }
}
