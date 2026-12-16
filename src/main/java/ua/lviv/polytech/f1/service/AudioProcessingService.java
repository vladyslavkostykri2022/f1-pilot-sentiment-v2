package ua.lviv.polytech.f1.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import ua.lviv.polytech.f1.model.SentimentResult;

@Service
@RequiredArgsConstructor
public class AudioProcessingService {

    private final SentimentAnalysisService sentimentService;

    public SentimentResult processSample(String pilotId, String language, String text) {
        return processSample(pilotId, language, text, "Локальний аудіофайл (без телеметрії)");
    }

    public SentimentResult processSample(String pilotId, String language, String text, String raceContext) {
        return sentimentService.analyze(pilotId, text, language, raceContext);
    }
}