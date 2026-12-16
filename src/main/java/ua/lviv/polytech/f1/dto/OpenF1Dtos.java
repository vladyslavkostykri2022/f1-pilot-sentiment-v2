package ua.lviv.polytech.f1.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

public class OpenF1Dtos {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record OpenF1Session(
            @JsonProperty("session_key") int sessionKey,
            @JsonProperty("meeting_name") String meetingName,
            @JsonProperty("session_name") String sessionName,
            @JsonProperty("circuit_short_name") String circuitShortName,
            @JsonProperty("country_name") String countryName,
            @JsonProperty("date_start") String dateStart,
            int year
    ) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record OpenF1Driver(
            @JsonProperty("driver_number") int driverNumber,
            @JsonProperty("name_acronym") String nameAcronym,
            @JsonProperty("full_name") String fullName,
            @JsonProperty("team_name") String teamName
    ) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record OpenF1TeamRadio(
            @JsonProperty("session_key") int sessionKey,
            @JsonProperty("driver_number") int driverNumber,
            String date,
            @JsonProperty("recording_url") String recordingUrl
    ) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record OpenF1Weather(
            String date,
            @JsonProperty("air_temperature") double airTemperature,
            @JsonProperty("track_temperature") double trackTemperature,
            int rainfall
    ) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record OpenF1Position(
            String date,
            @JsonProperty("driver_number") Integer driverNumber,
            Integer position
    ) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record OpenF1RaceControl(
            String date,
            String category,
            String flag,
            String message,
            @JsonProperty("lap_number") Integer lapNumber
    ) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record OpenF1Lap(
            @JsonProperty("date_start") String dateStart,
            @JsonProperty("lap_number") int lapNumber,
            @JsonProperty("lap_duration") Double lapDuration
    ) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record OpenF1Stint(
            @JsonProperty("lap_start") Integer lapStart,
            @JsonProperty("lap_end") Integer lapEnd,
            String compound,
            @JsonProperty("tyre_age_at_start") Integer tyreAgeAtStart
    ) {}
}