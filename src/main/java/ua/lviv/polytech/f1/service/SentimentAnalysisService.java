package ua.lviv.polytech.f1.service;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import ua.lviv.polytech.f1.model.SentimentResult;

import java.time.Instant;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class SentimentAnalysisService {

    private final OllamaService ollamaService;

    @Value("${ollama.enabled:true}")
    private boolean ollamaEnabled;

    public SentimentResult analyze(String text, String language) {
        return analyze("UNKNOWN", text, language, "Локальний аудіофайл (без телеметрії)");
    }

    public SentimentResult analyze(String pilotId, String text, String language, String raceContext) {
        if (text == null || text.isBlank()) {
            SentimentResult emptyResult = new SentimentResult();
            emptyResult.setId(UUID.randomUUID());
            emptyResult.setTimestamp(Instant.now());
            emptyResult.setPilotId(pilotId);
            emptyResult.setPolarity("NEUTRAL");
            emptyResult.setStressLevel(0.0);
            emptyResult.setConfidence(1.0);
            emptyResult.setDominantEmotion("CALM");
            emptyResult.setEmotions("neutral:0.00");
            emptyResult.setExplanation("Мовлення у фрагменті не розпізнано.");
            emptyResult.setRaceContext(raceContext);
            emptyResult.setAnalysisSource("SYSTEM_CHECK");
            return emptyResult;
        }
        if (ollamaEnabled) {
            try {
                return ollamaService.analyzeWithContext(pilotId, text, raceContext);
            } catch (Exception e) {
                System.err.println("[SentimentAnalysisService] Помилка Ollama, перехід на словниковий метод: " + e.getMessage());
            }
        }
        return analyzeWithLexicon(pilotId, text, raceContext);
    }

    // Детермінований базовий метод із бакалаврської роботи (без випадкового шуму)
    public SentimentResult analyzeWithLexicon(String pilotId, String text, String raceContext) {
        String lowerText = text.toLowerCase().trim();
        int stressScore = 0;
        int positiveScore = 0;

        String[] stressWords = {"no", "can't", "gone", "crash", "problem", "tyre",
                "lose", "fuck", "shit", "oh no", "help", "danger", "slow", "late", "box box"};
        String[] positiveWords = {"good", "great", "yes", "podium", "win",
                "perfect", "nice", "excellent"};

        for (String word : stressWords) {
            if (lowerText.contains(word)) stressScore++;
        }
        for (String word : positiveWords) {
            if (lowerText.contains(word)) positiveScore++;
        }

        double stressLevel = Math.max(0.0, Math.min(0.95, (stressScore * 0.25) - (positiveScore * 0.2)));
        String polarity = (stressLevel > 0.68) ? "NEGATIVE" : (stressLevel < 0.32) ? "POSITIVE" : "NEUTRAL";
        String emotion = (stressLevel > 0.68) ? "FRUSTRATION" : (stressLevel < 0.32) ? "CALM" : "NEUTRAL";

        SentimentResult result = new SentimentResult();
        result.setId(UUID.randomUUID());
        result.setTimestamp(Instant.now());
        result.setPilotId(pilotId);
        result.setPolarity(polarity);
        result.setStressLevel(Math.round(stressLevel * 100.0) / 100.0);
        result.setConfidence(0.85);
        result.setDominantEmotion(emotion);
        result.setEmotions("stress:" + String.format("%.2f", stressLevel));
        result.setExplanation("Оцінено за словником ключових слів (резервний режим).");
        result.setRaceContext(raceContext);
        result.setAnalysisSource("LEXICON_FALLBACK");

        return result;
    }
}