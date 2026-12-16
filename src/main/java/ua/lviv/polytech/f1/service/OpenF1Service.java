package ua.lviv.polytech.f1.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import ua.lviv.polytech.f1.dto.OpenF1Dtos.*;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

@Service
public class OpenF1Service {

    private static final String BASE_URL = "https://api.openf1.org/v1";
    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final Map<String, String> responseCache = new ConcurrentHashMap<>();

    public OpenF1Service(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(8000);
        factory.setReadTimeout(30000);
        this.restClient = RestClient.builder()
                .requestFactory(factory)
                .build();
    }

    private String fetchJson(String urlTemplate, Object... uriVars) throws Exception {
        String cacheKey = urlTemplate + "_" + Arrays.toString(uriVars);
        if (responseCache.containsKey(cacheKey)) {
            return responseCache.get(cacheKey);
        }

        for (int attempt = 1; attempt <= 2; attempt++) {
            try {
                Thread.sleep(300);
                String body = restClient.get()
                        .uri(urlTemplate, uriVars)
                        .retrieve()
                        .body(String.class);
                if (body != null && !body.isBlank()) {
                    responseCache.put(cacheKey, body);
                }
                return body;
            } catch (HttpClientErrorException.TooManyRequests e) {
                if (attempt == 2) throw e;
                Thread.sleep(1200);
            }
        }
        return "[]";
    }

    public List<OpenF1Session> getSessions(int year) throws Exception {
        String json = fetchJson(BASE_URL + "/sessions?year={year}&session_type=Race", year);
        return objectMapper.readValue(json, new TypeReference<>() {});
    }

    public List<OpenF1Driver> getDrivers(int sessionKey) throws Exception {
        String json = fetchJson(BASE_URL + "/drivers?session_key={key}", sessionKey);
        return objectMapper.readValue(json, new TypeReference<>() {});
    }

    public List<OpenF1TeamRadio> getTeamRadios(int sessionKey, int driverNumber) throws Exception {
        String json = fetchJson(BASE_URL + "/team_radio?session_key={key}&driver_number={num}", sessionKey, driverNumber);
        return objectMapper.readValue(json, new TypeReference<>() {});
    }

    public byte[] downloadAudio(String recordingUrl) {
        return restClient.get()
                .uri(recordingUrl)
                .retrieve()
                .body(byte[].class);
    }

    public String buildRaceContext(int sessionKey, int driverNumber, String radioDateIso) {
        StringBuilder context = new StringBuilder();
        Instant targetTime = parseInstant(radioDateIso);
        Integer currentLap = null;

        try {
            String lapsJson = fetchJson(BASE_URL + "/laps?session_key={key}&driver_number={num}", sessionKey, driverNumber);
            List<OpenF1Lap> laps = objectMapper.readValue(lapsJson, new TypeReference<>() {});
            OpenF1Lap activeLap = laps.stream()
                    .filter(l -> l.dateStart() != null && !parseInstant(l.dateStart()).isAfter(targetTime))
                    .reduce((first, second) -> second)
                    .orElse(null);
            if (activeLap != null) {
                currentLap = activeLap.lapNumber();
                context.append("Коло: ").append(currentLap).append(". ");
            }
        } catch (Exception ignored) {}

        if (currentLap != null) {
            try {
                final int lapNum = currentLap;
                String stintsJson = fetchJson(BASE_URL + "/stints?session_key={key}&driver_number={num}", sessionKey, driverNumber);
                List<OpenF1Stint> stints = objectMapper.readValue(stintsJson, new TypeReference<>() {});
                stints.stream()
                        .filter(s -> s.lapStart() != null && s.lapStart() <= lapNum
                                && (s.lapEnd() == null || s.lapEnd() >= lapNum))
                        .findFirst()
                        .ifPresent(s -> {
                            int startAge = s.tyreAgeAtStart() != null ? s.tyreAgeAtStart() : 0;
                            int age = startAge + (lapNum - s.lapStart());
                            context.append(String.format("Шина: %s (вік %d кіл). ", s.compound(), age));
                        });
            } catch (Exception ignored) {}
        }

        try {
            String weatherJson = fetchJson(BASE_URL + "/weather?session_key={key}", sessionKey);
            List<OpenF1Weather> weatherList = objectMapper.readValue(weatherJson, new TypeReference<>() {});
            weatherList.stream()
                    .min(Comparator.comparingLong(w -> Math.abs(parseInstant(w.date()).toEpochMilli() - targetTime.toEpochMilli())))
                    .ifPresent(w -> context.append(String.format(
                            "Погода: повітря %.1f°C, асфальт %.1f°C, дощ: %s. ",
                            w.airTemperature(), w.trackTemperature(), w.rainfall() > 0 ? "ТАК" : "ні"
                    )));
        } catch (Exception ignored) {}

        try {
            String posJson = fetchJson(BASE_URL + "/position?session_key={key}&driver_number={num}", sessionKey, driverNumber);
            List<OpenF1Position> posList = objectMapper.readValue(posJson, new TypeReference<>() {});
            posList.stream()
                    .filter(p -> p.position() != null && !parseInstant(p.date()).isAfter(targetTime))
                    .reduce((first, second) -> second)
                    .ifPresent(p -> context.append("Поточна позиція пілота: P").append(p.position()).append(". "));
        } catch (Exception ignored) {}

        try {
            String rcJson = fetchJson(BASE_URL + "/race_control?session_key={key}", sessionKey);
            List<OpenF1RaceControl> rcList = objectMapper.readValue(rcJson, new TypeReference<>() {});
            String ownCarMarker = "CAR " + driverNumber + " ";
            rcList.stream()
                    .filter(rc -> rc.message() != null && !parseInstant(rc.date()).isAfter(targetTime))
                    .filter(rc -> {
                        String msg = rc.message().toUpperCase();
                        return !msg.contains("CAR ") || msg.contains(ownCarMarker);
                    })
                    .reduce((first, second) -> second)
                    .ifPresent(rc -> context.append("Подія на трасі: ").append(rc.message()).append("."));
        } catch (Exception ignored) {}

        return context.toString().trim();
    }

    /**
     * Формує повне, об'єктивне досьє всієї гонки (всі 20 пілотів, стратегія шин, події, погода)
     * без прив'язки до конкретного типу запитання.
     */
    public String buildFullRaceDossier(int sessionKey) {
        StringBuilder dossier = new StringBuilder();

        Map<Integer, String> driversMap = new HashMap<>();
        try {
            for (OpenF1Driver d : getDrivers(sessionKey)) {
                driversMap.put(d.driverNumber(),
                        String.format("%s (%s)", d.fullName(), d.teamName()));
            }
        } catch (Exception ignored) {}

        // 1. Повна підсумкова таблиця всіх пілотів (від 1-го до 20-го місця)
        try {
            String posJson = fetchJson(BASE_URL + "/position?session_key={key}", sessionKey);
            List<OpenF1Position> allPositions = objectMapper.readValue(posJson, new TypeReference<>() {});

            Map<Integer, Integer> startPos = new HashMap<>();
            Map<Integer, Integer> finishPos = new HashMap<>();

            allPositions.stream()
                    .filter(p -> p.driverNumber() != null && p.position() != null)
                    .sorted(Comparator.comparing(p -> parseInstant(p.date())))
                    .forEach(p -> {
                        startPos.putIfAbsent(p.driverNumber(), p.position());
                        finishPos.put(p.driverNumber(), p.position());
                    });

            if (!finishPos.isEmpty()) {
                dossier.append("ПІДСУМКОВА ТАБЛИЦЯ ФІНІШУ (ВСІ ПІЛОТИ):\n");
                finishPos.entrySet().stream()
                        .sorted(Map.Entry.comparingByValue())
                        .forEach(entry -> {
                            int num = entry.getKey();
                            int fin = entry.getValue();
                            int st = startPos.getOrDefault(num, fin);
                            int diff = st - fin;
                            String progress = diff > 0 ? "+" + diff : (diff < 0 ? String.valueOf(diff) : "0");
                            String name = driversMap.getOrDefault(num, "Пілот #" + num);
                            dossier.append(String.format(
                                    "Фініш: %d-е місце | Пілот: %s | Старт: %d-е місце | Прогрес: %s\n",
                                    fin, name, st, progress
                            ));
                        });
                dossier.append("\n");
            }
        } catch (Exception e) {
            System.err.println("[OpenF1] Помилка завантаження позицій: " + e.getMessage());
        }

        // 2. Хронологія подій дирекції гонки (прапори, машина безпеки, штрафи, погода)
        try {
            String rcJson = fetchJson(BASE_URL + "/race_control?session_key={key}", sessionKey);
            List<OpenF1RaceControl> rcList = objectMapper.readValue(rcJson, new TypeReference<>() {});

            List<String> keyEvents = rcList.stream()
                    .filter(rc -> rc.message() != null)
                    .filter(rc -> {
                        String m = rc.message().toUpperCase();
                        return m.contains("RED") || m.contains("SAFETY CAR") || m.contains("CHEQUERED")
                                || m.contains("SUSPENDED") || m.contains("RESUMED") || m.contains("RAIN")
                                || m.contains("PENALTY") || m.contains("INVESTIGATION") || m.contains("RETIRED");
                    })
                    .map(rc -> (rc.lapNumber() != null ? "Коло " + rc.lapNumber() + ": " : "") + rc.message())
                    .distinct()
                    .limit(18)
                    .toList();

            if (!keyEvents.isEmpty()) {
                dossier.append("ПОДІЇ ДИРЕКЦІЇ ГОНКИ ТА ІНЦИДЕНТИ:\n");
                keyEvents.forEach(ev -> dossier.append("- ").append(ev).append("\n"));
                dossier.append("\n");
            }
        } catch (Exception ignored) {}

        // 3. Погодні умови за всю дистанцію
        try {
            String weatherJson = fetchJson(BASE_URL + "/weather?session_key={key}", sessionKey);
            List<OpenF1Weather> weatherList = objectMapper.readValue(weatherJson, new TypeReference<>() {});
            if (!weatherList.isEmpty()) {
                long rainTicks = weatherList.stream().filter(w -> w.rainfall() > 0).count();
                double avgAir = weatherList.stream().mapToDouble(OpenF1Weather::airTemperature).average().orElse(0);
                double avgTrack = weatherList.stream().mapToDouble(OpenF1Weather::trackTemperature).average().orElse(0);
                dossier.append(String.format(
                        "ПОГОДНІ УМОВИ: середня температура повітря %.1f°C, асфальту %.1f°C; опади фіксувалися у %d з %d замірів (%s).\n",
                        avgAir, avgTrack, rainTicks, weatherList.size(),
                        rainTicks > 0 ? "дощова/змінна погода" : "суха погода"
                ));
            }
        } catch (Exception ignored) {}

        String result = dossier.toString().trim();
        return result.isEmpty() ? "Дані телеметрії для цієї гонки ще не опубліковані в OpenF1." : result;
    }

    private Instant parseInstant(String isoDate) {
        try {
            return OffsetDateTime.parse(isoDate).toInstant();
        } catch (Exception e) {
            return Instant.now();
        }
    }
}