package ua.lviv.polytech.f1.service;

import org.springframework.stereotype.Service;
import org.vosk.Model;
import org.vosk.Recognizer;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;

@Service
public class VoskSpeechToTextService {

    private final Model model;

    public VoskSpeechToTextService() throws IOException {
        this.model = new Model("src/main/resources/vosk-model-small-en");
    }

    public String transcribe(byte[] audioBytes) throws Exception {
        try (AudioInputStream originalStream = AudioSystem.getAudioInputStream(
                new BufferedInputStream(new ByteArrayInputStream(audioBytes)))) {

            AudioFormat baseFormat = originalStream.getFormat();

            AudioFormat decodedFormat = new AudioFormat(
                    AudioFormat.Encoding.PCM_SIGNED,
                    baseFormat.getSampleRate(),
                    16,
                    baseFormat.getChannels(),
                    baseFormat.getChannels() * 2,
                    baseFormat.getSampleRate(),
                    false
            );
            AudioInputStream pcmStream = AudioSystem.getAudioInputStream(decodedFormat, originalStream);

            AudioFormat targetFormat = new AudioFormat(
                    AudioFormat.Encoding.PCM_SIGNED,
                    16000.0f,
                    16,
                    1,
                    2,
                    16000.0f,
                    false
            );

            // Смуговий фільтр (300–3400 Гц) без повторного pre-emphasis
            double dt = 1.0 / 16000.0;
            double alphaHp = (1.0 / (2.0 * Math.PI * 300.0)) / ((1.0 / (2.0 * Math.PI * 300.0)) + dt);
            double alphaLp = dt / ((1.0 / (2.0 * Math.PI * 3400.0)) + dt);

            double prevX = 0.0;
            double prevYHp = 0.0;
            double prevYLp = 0.0;

            try (AudioInputStream voskReadyStream = AudioSystem.getAudioInputStream(targetFormat, pcmStream);
                 Recognizer recognizer = new Recognizer(model, 16000)) {

                recognizer.setWords(true);
                byte[] buffer = new byte[4096];
                int nbytes;
                while ((nbytes = voskReadyStream.read(buffer)) >= 0) {
                    if (nbytes > 0) {
                        for (int i = 0; i + 1 < nbytes; i += 2) {
                            short sample = (short) ((buffer[i + 1] << 8) | (buffer[i] & 0xFF));
                            double x = sample;
                            double yHp = alphaHp * (prevYHp + x - prevX);
                            double yLp = prevYLp + alphaLp * (yHp - prevYLp);
                            prevX = x;
                            prevYHp = yHp;
                            prevYLp = yLp;

                            int filtered = (int) Math.max(-32768, Math.min(32767, Math.round(yLp)));
                            buffer[i] = (byte) (filtered & 0xFF);
                            buffer[i + 1] = (byte) ((filtered >> 8) & 0xFF);
                        }
                        recognizer.acceptWaveForm(buffer, nbytes);
                    }
                }

                String result = recognizer.getFinalResult();
                if (result.contains("\"text\" : \"")) {
                    String text = result.split("\"text\" : \"")[1].split("\"")[0].trim();
                    return text.isEmpty() ? "" : text;
                }
                return "";
            }
        }
    }
}