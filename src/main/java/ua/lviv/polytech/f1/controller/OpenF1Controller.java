package ua.lviv.polytech.f1.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import ua.lviv.polytech.f1.dto.OpenF1Dtos.*;
import ua.lviv.polytech.f1.model.SentimentResult;
import ua.lviv.polytech.f1.repository.SentimentResultRepository;
import ua.lviv.polytech.f1.service.AudioProcessingService;
import ua.lviv.polytech.f1.service.OllamaService;
import ua.lviv.polytech.f1.service.OpenF1Service;
import ua.lviv.polytech.f1.service.VoskSpeechToTextService;

import java.util.List;
import java.util.Map;

@Controller
@RequiredArgsConstructor
public class OpenF1Controller {

    private final OpenF1Service openF1Service;
    private final VoskSpeechToTextService voskService;
    private final AudioProcessingService processingService;
    private final SentimentResultRepository resultRepository;
    private final OllamaService ollamaService;

    @GetMapping("/api/openf1/sessions")
    @ResponseBody
    public List<OpenF1Session> fetchSessions(@RequestParam(defaultValue = "2024") int year) throws Exception {
        return openF1Service.getSessions(year);
    }

    @GetMapping("/api/openf1/drivers")
    @ResponseBody
    public List<OpenF1Driver> fetchDrivers(@RequestParam int sessionKey) throws Exception {
        return openF1Service.getDrivers(sessionKey);
    }

    @GetMapping("/api/openf1/radios")
    @ResponseBody
    public List<OpenF1TeamRadio> fetchRadios(@RequestParam int sessionKey, @RequestParam int driverNumber) throws Exception {
        return openF1Service.getTeamRadios(sessionKey, driverNumber);
    }

    @PostMapping("/analyze-openf1")
    public String analyzeOpenF1Radio(@RequestParam int sessionKey,
                                     @RequestParam String sessionName,
                                     @RequestParam int driverNumber,
                                     @RequestParam String pilotAcronym,
                                     @RequestParam String recordingUrl,
                                     @RequestParam String radioDate,
                                     Model model) {
        try {
            byte[] mp3Bytes = openF1Service.downloadAudio(recordingUrl);
            String transcribedText = voskService.transcribe(mp3Bytes);
            String raceContext = openF1Service.buildRaceContext(sessionKey, driverNumber, radioDate);

            String driverFullInfo = openF1Service.getDrivers(sessionKey).stream()
                    .filter(d -> d.driverNumber() == driverNumber)
                    .findFirst()
                    .map(d -> d.fullName() + " (" + d.teamName() + ")")
                    .orElse(pilotAcronym);

            SentimentResult result = processingService.processSample(driverFullInfo, "en", transcribedText, raceContext);
            result.setPilotId(pilotAcronym);
            result.setPilotFullName(driverFullInfo);
            result.setTranscribedText(transcribedText);
            result.setSessionName(sessionName);
            resultRepository.save(result);

            model.addAttribute("result", result);
            model.addAttribute("text", transcribedText);
            model.addAttribute("filename", "OpenF1: " + sessionName + " (" + radioDate + ")");
            return "result";
        } catch (Exception e) {
            model.addAttribute("error", "Помилка обробки OpenF1: " + e.getMessage());
            return "index";
        }
    }

    @GetMapping("/api/analyst/sessions")
    @ResponseBody
    public List<String> getStoredSessions() {
        return resultRepository.findAll().stream()
                .map(SentimentResult::getSessionName)
                .filter(s -> s != null && !s.isBlank())
                .distinct()
                .toList();
    }

    @PostMapping("/api/analyst/ask")
    @ResponseBody
    public Map<String, String> askAnalyst(@RequestBody Map<String, Object> payload) {
        Object rawKey = payload.get("sessionKey");
        if (rawKey == null || rawKey.toString().isBlank()) {
            return Map.of("answer", "Будь ласка, спочатку оберіть сезон та конкретне Гран-прі зі списку.");
        }

        int sessionKey;
        try {
            sessionKey = Integer.parseInt(rawKey.toString());
        } catch (NumberFormatException e) {
            return Map.of("answer", "Некоректний ідентифікатор сесії перегонів.");
        }

        String sessionName = String.valueOf(payload.getOrDefault("sessionName", ""));
        String circuitShortName = String.valueOf(payload.getOrDefault("circuitShortName", ""));
        String year = String.valueOf(payload.getOrDefault("year", ""));
        String question = String.valueOf(payload.getOrDefault("question", "")).trim();

        if (question.isEmpty()) {
            return Map.of("answer", "Введіть запитання або оберіть один зі швидких сценаріїв аналізу.");
        }

        // Підбираємо всі збережені у базі H2 радіозаписи саме для цієї гонки
        List<SentimentResult> matchingRecords = resultRepository.findAll().stream()
                .filter(r -> {
                    String stored = r.getSessionName();
                    if (stored == null || stored.isBlank()) return false;
                    if (stored.equalsIgnoreCase(sessionName)) return true;
                    boolean sameYear = !year.isBlank() && stored.contains(year);
                    boolean sameCircuit = !circuitShortName.isBlank()
                            && stored.toLowerCase().contains(circuitShortName.toLowerCase());
                    return sameYear && sameCircuit;
                })
                .toList();

        String fullRaceDossier = openF1Service.buildFullRaceDossier(sessionKey);

        try {
            String answer = ollamaService.askRaceAnalyst(sessionName, question, fullRaceDossier, matchingRecords);
            return Map.of("answer", answer);
        } catch (Exception e) {
            return Map.of("answer", "Помилка звернення до Ollama: " + e.getMessage());
        }
    }
}