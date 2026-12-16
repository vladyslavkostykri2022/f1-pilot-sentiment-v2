package ua.lviv.polytech.f1.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import java.util.Map;

public class OllamaDtos {

    public record ChatMessage(String role, String content) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record OllamaChatRequest(
            String model,
            List<ChatMessage> messages,
            String format,
            boolean stream,
            Map<String, Object> options
    ) {}

    public record OllamaChatResponse(
            String model,
            ChatMessage message,
            boolean done
    ) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record LlmSentimentPayload(
            String polarity,
            @JsonAlias({"stress_level", "stress"}) Double stressLevel,
            @JsonAlias({"confidence_score"}) Double confidence,
            @JsonAlias({"dominant_emotion", "emotion"}) String dominantEmotion,
            @JsonAlias({"summary_en"}) String summaryEn,
            String explanation
    ) {}
}