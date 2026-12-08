package org.gregochr.home.hue.bridge;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.regex.Pattern;

/**
 * Reads the Hue application key from its file (a compose secret). The key's value never comes from a Spring
 * property or an environment variable. A missing, unreadable, empty or malformed file fails startup with a message
 * that points to docs/SETUP.md and never contains the key.
 */
public final class AppKeyFile {

    private static final Pattern VISIBLE_ASCII = Pattern.compile("[\\x21-\\x7E]+");
    private static final String SEE_SETUP = " See docs/SETUP.md, \"Making a new key, or revoking the old one\".";

    private AppKeyFile() {
    }

    /**
     * Reads the key once.
     *
     * @param file the key file
     * @return the key
     * @throws IllegalStateException if the file is missing, unreadable, empty or holds something that is not a key
     */
    public static AppKey read(Path file) {
        String text;
        try {
            text = Files.readString(file, StandardCharsets.UTF_8);
        } catch (NoSuchFileException e) {
            throw new IllegalStateException("The Hue app key file " + file + " does not exist." + SEE_SETUP, e);
        } catch (IOException e) {
            throw new IllegalStateException("The Hue app key file " + file + " cannot be read." + SEE_SETUP, e);
        }
        String key = text.strip();
        if (key.isEmpty()) {
            throw new IllegalStateException("The Hue app key file " + file + " is empty." + SEE_SETUP);
        }
        if (!VISIBLE_ASCII.matcher(key).matches()) {
            throw new IllegalStateException("The Hue app key file " + file
                + " holds more than one word or characters a key cannot have." + SEE_SETUP);
        }
        return new AppKey(key);
    }
}
