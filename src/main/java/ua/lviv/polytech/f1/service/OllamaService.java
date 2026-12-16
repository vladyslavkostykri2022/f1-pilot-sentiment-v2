package ua.lviv.polytech.f1.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import ua.lviv.polytech.f1.dto.OllamaDtos.*;
import ua.lviv.polytech.f1.model.SentimentResult;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

@Service
public class OllamaService {

    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;

    @Value("${ollama.api.url}")
    private String ollamaApiUrl;

    @Value("${ollama.model}")
    private String modelName;

    public OllamaService(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    private String sendChatRequest(OllamaChatRequest request) throws Exception {
        String jsonBody = objectMapper.writeValueAsString(request);

        HttpRequest httpRequest = HttpRequest.newBuilder()
                .uri(URI.create(ollamaApiUrl))
                .timeout(Duration.ofSeconds(180))
                .header("Content-Type", "application/json; charset=UTF-8")
                .POST(HttpRequest.BodyPublishers.ofString(jsonBody, StandardCharsets.UTF_8))
                .build();

        HttpResponse<String> response = httpClient.send(
                httpRequest,
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)
        );

        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IllegalStateException("Ollama HTTP " + response.statusCode() + ": " + response.body());
        }
        if (response.body() == null || response.body().isBlank()) {
            throw new IllegalStateException("Порожня відповідь від сервера Ollama");
        }
        return response.body();
    }

    public SentimentResult analyzeWithContext(String pilotId, String text, String raceContext) throws Exception {
        String systemPrompt = """
                You are a Formula 1 race engineer and telemetry analyst.
                Analyze the radio message together with the OpenF1 telemetry context.

                STEPS:
                1. Write "summaryEn": ONE simple, factual English sentence (10-16 words) combining the telemetry (lap, tyres, rain, position, session state) and the driver's intent. Ignore speech-to-text noise.
                2. Write "explanation": an accurate, natural Ukrainian translation of "summaryEn" using proper F1 terminology (e.g., "святкує перемогу", "проміжні шини", "піт-стоп", "втрата зчеплення").
                3. Keep metrics consistent:
                   - P1-P3 and SESSION FINISHED -> polarity: "POSITIVE", dominantEmotion: "EUPHORIA", stressLevel: 0.15-0.30.
                   - Tactical weather/tyre discussion -> polarity: "NEUTRAL", dominantEmotion: "URGENCY" or "CALM", stressLevel: 0.45-0.60.
                   - Car issues, heavy rain risk, or anger -> polarity: "NEGATIVE", dominantEmotion: "FRUSTRATION" or "URGENCY", stressLevel: 0.65-0.90.
                4. Return ONLY valid JSON.

                Format example:
                {
                  "polarity": "NEUTRAL",
                  "stressLevel": 0.48,
                  "confidence": 0.89,
                  "dominantEmotion": "URGENCY",
                  "summaryEn": "On lap 18 in wet conditions on intermediate tyres, the engineer discusses the timing for a pit stop.",
                  "explanation": "На 18-му колі під час дощу на проміжних шинах інженер обговорює час заїзду на піт-стоп."
                }
                """;

        String userPrompt = String.format(
                "Driver: %s\nTelemetry: %s\nRadio Transcript: \"%s\"\n\nReturn JSON with summaryEn and natural Ukrainian explanation:",
                pilotId,
                (raceContext != null && !raceContext.isBlank()) ? raceContext : "No telemetry available",
                text
        );

        OllamaChatRequest request = new OllamaChatRequest(
                modelName,
                List.of(
                        new ChatMessage("system", systemPrompt),
                        new ChatMessage("user", userPrompt)
                ),
                "json",
                false,
                Map.of(
                        "temperature", 0.15,
                        "repeat_penalty", 1.25,
                        "top_p", 0.85,
                        "num_predict", 320
                )
        );

        String rawResponse = sendChatRequest(request);
        OllamaChatResponse response = objectMapper.readValue(rawResponse, OllamaChatResponse.class);
        LlmSentimentPayload payload = objectMapper.readValue(
                response.message().content(),
                LlmSentimentPayload.class
        );

        String rawPolarity = payload.polarity() != null ? payload.polarity().trim().toUpperCase() : "";
        String cleanPolarity = Set.of("POSITIVE", "NEGATIVE", "NEUTRAL").contains(rawPolarity)
                ? rawPolarity
                : "NEUTRAL";

        String rawEmotion = payload.dominantEmotion() != null ? payload.dominantEmotion().trim().toUpperCase() : "";
        String cleanEmotion = Set.of("FRUSTRATION", "URGENCY", "PANIC", "CALM", "RELIEF", "EUPHORIA").contains(rawEmotion)
                ? rawEmotion
                : (cleanPolarity.equals("NEGATIVE") ? "FRUSTRATION" : cleanPolarity.equals("POSITIVE") ? "EUPHORIA" : "CALM");

        double rawStress = (payload.stressLevel() != null && payload.stressLevel() > 0.0)
                ? payload.stressLevel()
                : (cleanPolarity.equals("NEGATIVE") ? 0.78 : cleanPolarity.equals("POSITIVE") ? 0.22 : 0.40);
        double cleanStress = Math.max(0.05, Math.min(0.98, Math.round(rawStress * 100.0) / 100.0));

        if (Set.of("EUPHORIA", "RELIEF").contains(cleanEmotion)) {
            cleanPolarity = "POSITIVE";
            if (cleanStress > 0.35) cleanStress = 0.22;
        } else if ("CALM".equals(cleanEmotion)) {
            if (cleanStress > 0.48) cleanStress = 0.36;
        } else if (Set.of("FRUSTRATION", "URGENCY", "PANIC").contains(cleanEmotion)) {
            cleanPolarity = "NEGATIVE";
            if (cleanStress < 0.60) cleanStress = 0.74;
        }

        double rawConf = (payload.confidence() != null && payload.confidence() > 0.0)
                ? payload.confidence()
                : 0.88;
        double cleanConfidence = Math.max(0.50, Math.min(0.99, Math.round(rawConf * 100.0) / 100.0));

        String cleanExplanation = sanitizeExplanation(payload.explanation());

        SentimentResult result = new SentimentResult();
        result.setId(UUID.randomUUID());
        result.setTimestamp(Instant.now());
        result.setPilotId(pilotId);
        result.setPolarity(cleanPolarity);
        result.setStressLevel(cleanStress);
        result.setConfidence(cleanConfidence);
        result.setDominantEmotion(cleanEmotion);
        result.setEmotions(cleanEmotion.toLowerCase() + ":" + String.format("%.2f", cleanStress));
        result.setExplanation(cleanExplanation);
        result.setRaceContext(raceContext);
        result.setAnalysisSource("OLLAMA_LLM");

        return result;
    }

    private String sanitizeExplanation(String raw) {
        if (raw == null || raw.isBlank()) {
            return "Аналіз виконано з урахуванням телеметрії та радіообміну.";
        }
        String text = raw.trim();
        String[] sentences = text.split("(?<=[.!?])\\s+");
        if (sentences.length > 1) {
            text = sentences[0].trim();
        }

        text = text
                .replace("визначає перемогу", "святкує перемогу")
                .replace("визначає фініш", "святкує фініш")
                .replace("практично через слова", "")
                .replace("через слова", "")
                .replace("інтермедіатами", "на проміжних шинах")
                .replace("шинах інтермедіатів", "проміжних шинах")
                .replace("  ", " ")
                .trim();

        if (text.endsWith(",")) {
            text = text.substring(0, text.length() - 1) + ".";
        } else if (!text.endsWith(".") && !text.endsWith("!") && !text.endsWith("?")) {
            text = text + ".";
        }

        return text.length() > 950 ? text.substring(0, 950) + "..." : text;
    }

    private String translateEmotionToUkrainian(String emotion) {
        if (emotion == null) return "нейтральний стан";
        return switch (emotion.trim().toUpperCase()) {
            case "EUPHORIA" -> "ейфорія";
            case "RELIEF" -> "полегшення";
            case "CALM" -> "спокій";
            case "URGENCY" -> "напруження";
            case "FRUSTRATION" -> "роздратування";
            case "PANIC" -> "паніка";
            default -> emotion.toLowerCase();
        };
    }

    /**
     * Універсальний аналітичний чат-бот.
     * Спирається на повну таблицю фінішу, події гонки та проаналізовані радіозаписи.
     */
    public String askRaceAnalyst(String sessionName,
                                 String question,
                                 String fullRaceDossier,
                                 List<SentimentResult> records) throws Exception {
        List<SentimentResult> validRecords = records.stream()
                .filter(r -> !"SYSTEM_CHECK".equalsIgnoreCase(r.getAnalysisSource()))
                .filter(r -> r.getTranscribedText() != null && !r.getTranscribedText().isBlank())
                .toList();

        Map<String, SentimentResult> uniqueMap = new LinkedHashMap<>();
        for (SentimentResult r : validRecords) {
            String key = (r.getPilotId() != null ? r.getPilotId() : "") + "|"
                    + (r.getRaceContext() != null && !r.getRaceContext().isBlank()
                    ? r.getRaceContext()
                    : r.getTranscribedText());
            uniqueMap.put(key, r);
        }
        List<SentimentResult> uniqueRecords = new ArrayList<>(uniqueMap.values());
        if (uniqueRecords.size() > 8) {
            uniqueRecords = uniqueRecords.subList(uniqueRecords.size() - 8, uniqueRecords.size());
        }

        StringBuilder radioFacts = new StringBuilder();
        if (uniqueRecords.isEmpty()) {
            radioFacts.append("Для цієї гонки окремі аудіозаписи радіообміну ще не аналізувалися в локальній базі.\n");
        } else {
            for (SentimentResult r : uniqueRecords) {
                String driverLabel = (r.getPilotFullName() != null && !r.getPilotFullName().isBlank())
                        ? r.getPilotFullName()
                        : (r.getPilotId() != null ? r.getPilotId() : "Пілот");
                String eventDesc = (r.getExplanation() != null && !r.getExplanation().isBlank())
                        ? r.getExplanation()
                        : r.getTranscribedText();
                radioFacts.append(String.format(
                        "- Пілот: %s | Суть радіоповідомлення: %s | Емоція: %s | Рівень стресу: %.2f | Контекст: %s\n",
                        driverLabel,
                        eventDesc,
                        translateEmotionToUkrainian(r.getDominantEmotion()),
                        r.getStressLevel(),
                        r.getRaceContext() != null ? r.getRaceContext() : "немає"
                ));
            }
        }

        String systemPrompt = """
                Ти — професійний аналітик Формули 1 та спортивний психолог.
                Твоє завдання — дати розгорнуту, точну та грамотну відповідь українською мовою на запитання користувача, використовуючи ПІДСУМКОВУ ТАБЛИЦЮ ФІНІШУ, ПОДІЇ ГОНКИ та РАДІООБМІН.

                ПРАВИЛА АНАЛІЗУ:
                1. Відповідай ВИКЛЮЧНО українською мовою.
                2. У таблиці фінішу чітко розрізняй фінішну позицію ("Фініш: X-е місце") та стартову ("Старт: Y-е місце"). Не плутай їх.
                3. Давай повноцінну аналітичну відповідь (не обмежуйся одним сухим реченням): поясни причини, контекст гонки, зміну позицій або психологічний стан пілотів залежно від суті запитання.
                4. Якщо запитання передбачає перелік (наприклад, призери, порівняння пілотів чи хронологія), структуруй відповідь логічно (абзацами або нумерованим списком).
                5. Спирайся лише на наведені факти. Якщо певної інформації немає в базі (наприклад, радіо конкретного пілота не аналізувалося), чесно вкажи це, але проаналізуй його виступ за даними таблиці фінішу.
                """;

        String userPrompt = String.format(
                "Гонка: %s\n\n%s\n\nПРОАНАЛІЗОВАНИЙ РАДІООБМІН З БАЗИ ДАНИХ:\n%s\nЗапитання користувача: %s\n\nДай обґрунтовану, грамотну відповідь українською мовою:",
                sessionName, fullRaceDossier, radioFacts, question
        );

        OllamaChatRequest request = new OllamaChatRequest(
                modelName,
                List.of(
                        new ChatMessage("system", systemPrompt),
                        new ChatMessage("user", userPrompt)
                ),
                null,
                false,
                Map.of(
                        "temperature", 0.25,
                        "repeat_penalty", 1.15,
                        "num_predict", 800
                )
        );

        String rawResponse = sendChatRequest(request);
        OllamaChatResponse response = objectMapper.readValue(rawResponse, OllamaChatResponse.class);
        if (response == null || response.message() == null || response.message().content() == null) {
            return "Не вдалося отримати відповідь від AI-аналітика.";
        }

        return response.message().content()
                .replace("**", "")
                .trim();
    }
}