package com.triage.tools;

import java.util.List;
import java.util.Map;

/**
 * Every tool the LLM can call has two parts:
 *  1. definition() - name + description + JSON schema. This is sent to the LLM so it knows the tool exists.
 *  2. run()        - the Java code we execute when the LLM asks for the tool. The LLM never runs anything itself.
 * All four tools are read-only.
 */
public interface DiagnosticTool {

    Map<String, Object> definition();

    /** Returns plain text that goes back to the LLM. Throwing an exception = the LLM sees an error message. */
    String run(Map<String, Object> input) throws Exception;

    @SuppressWarnings("unchecked")
    default String name() {
        return (String) ((Map<String, Object>) definition().get("function")).get("name");
    }

    /** Builds a tool definition in the standard "function calling" JSON format. */
    static Map<String, Object> define(String name, String description, Map<String, Object> properties, String... required) {
        return Map.of("type", "function",
                "function", Map.of(
                        "name", name,
                        "description", description,
                        "parameters", Map.of("type", "object", "properties", properties, "required", List.of(required))));
    }

    static Map<String, Object> param(String type, String description) {
        return Map.of("type", type, "description", description);
    }
}
