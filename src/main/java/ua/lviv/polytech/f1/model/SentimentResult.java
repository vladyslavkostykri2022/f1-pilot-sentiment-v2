package ua.lviv.polytech.f1.model;

import jakarta.persistence.*;
import lombok.Data;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "sentiment_results")
@Data
public class SentimentResult {

    @Id
    private UUID id;

    private Instant timestamp;
    private String pilotId;

    @Column(length = 150)
    private String pilotFullName;

    private String sessionName;

    @Column(length = 2000)
    private String transcribedText;

    @Column(length = 30)
    private String polarity;

    private double stressLevel;
    private double confidence;

    @Column(length = 50)
    private String dominantEmotion;

    @Column(length = 500)
    private String emotions;

    @Column(length = 1000)
    private String explanation;

    @Column(length = 1000)
    private String raceContext;

    @Column(length = 50)
    private String analysisSource;

    @PrePersist
    public void prePersist() {
        if (this.id == null) {
            this.id = UUID.randomUUID();
        }
        if (this.timestamp == null) {
            this.timestamp = Instant.now();
        }
    }
}