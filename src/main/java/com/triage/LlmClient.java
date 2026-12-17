package com.triage;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Map;

/**
 * Talks to the LLM. Uses the "OpenAI-compatible chat completions" HTTP format, which Ollama, Gemini,
 * Groq, OpenAI and others all accept. So switching LLM = changing base-url / model / api-key in config:
 *   default profile -> Ollama running on this laptop (free, no key)
 *   gemini profile  -> Google Gemini API (see application-gemini.properties)
 */
@Component
public class LlmClient {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final RestClient http;
    private final String model;

    public LlmClient(@Value("${triage.llm.base-url}") String baseUrl,
                     @Value("${triage.llm.model}") String model,
                     @Value("${triage.llm.api-key:}") String apiKey) {
        this.model = model;
        this.http = RestClient.builder()
                .baseUrl(baseUrl)
                .defaultHeader("Authorization", "Bearer " + apiKey) // ignored by Ollama
                .build();
    }

    /**
     * Sends the whole conversation + tool definitions. Returns the assistant's reply message, e.g.
     * {"role":"assistant","content":"...","tool_calls":[{"id":"call_1","function":{"name":"search_logs","arguments":"{...}"}}]}
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> chat(List<Map<String, Object>> messages, List<Map<String, Object>> tools) {
        Map<String, Object> request = Map.of(
                "model", model,
                "messages", messages,
                "tools", tools,
                "temperature", 0); // same input -> (nearly) same investigation, good for evaluation
        Map<String, Object> response = http.post().uri("/chat/completions").body(request).retrieve().body(Map.class);
        List<Map<String, Object>> choices = (List<Map<String, Object>>) response.get("choices");
        return (Map<String, Object>) choices.get(0).get("message");
    }

    /** Tool arguments arrive as a JSON string. Bad JSON -> empty map, and the tool reports what is missing. */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> arguments(Map<String, Object> toolCall) {
        Object raw = ((Map<String, Object>) toolCall.get("function")).get("arguments");
        if (raw instanceof Map<?, ?> map) return (Map<String, Object>) map;
        try {
            return JSON.readValue((String) raw, Map.class);
        } catch (Exception e) {
            return Map.of();
        }
    }

    public String model() {
        return model;
    }
}
