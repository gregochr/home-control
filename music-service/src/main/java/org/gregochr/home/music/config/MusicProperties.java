package org.gregochr.home.music.config;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Locale;
import java.util.regex.Pattern;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * The {@code music} section of {@code config.yaml}. Every key is optional (ADR-0023).
 *
 * @param serverPort the port the service listens on (mapped to {@code server.port})
 * @param file the owner's list
 * @param readPeriod how often the file is read; a change is used once two reads running are the same, from 1 s to 60 s
 * @param country the two letters of Apple's store, such as {@code gb}; without it Apple is not called
 */
@ConfigurationProperties("music")
public record MusicProperties(@DefaultValue("8785") int serverPort,
        @DefaultValue("/music/music.yaml") Path file, @DefaultValue("3s") Duration readPeriod, String country) {

    private static final Duration MINIMUM = Duration.ofSeconds(1);
    private static final Duration MAXIMUM = Duration.ofSeconds(60);
    private static final Pattern TWO_LETTERS = Pattern.compile("[a-z]{2}");

    /**
     * Checks the period and the country, so a bad one fails start-up. A blank country is none.
     *
     * @throws IllegalArgumentException if the period is under 1 s or over 60 s, or the country is not two letters
     */
    public MusicProperties {
        if (readPeriod.compareTo(MINIMUM) < 0 || readPeriod.compareTo(MAXIMUM) > 0) {
            throw new IllegalArgumentException("music.read-period must be from 1s to 60s");
        }
        country = country == null || country.isBlank() ? null : country.toLowerCase(Locale.ROOT);
        if (country != null && !TWO_LETTERS.matcher(country).matches()) {
            throw new IllegalArgumentException("music.country must be two letters, such as gb");
        }
    }
}
