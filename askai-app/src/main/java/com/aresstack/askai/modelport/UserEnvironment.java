package com.aresstack.askai.modelport;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/**
 * Environment variables for API keys, including a Windows user variable set after the process (or the IDE or Gradle
 * daemon that started it) began: Windows hands a process the environment of its parent at start, so
 * {@link System#getenv} misses a variable the user added later in the system settings. When it does, the user's
 * stored value is read once from {@code HKCU\Environment} ({@code reg query}) and kept for the process. The value
 * is never logged.
 */
public final class UserEnvironment {

    /** Reads a value from the user's stored variables; a seam for tests. */
    interface Registry {
        String read(String name);
    }

    private static final Map<String, String> CACHE = new ConcurrentHashMap<String, String>();

    private UserEnvironment() {
    }

    /** {@link System#getenv}, else (Windows) the stored user variable. */
    public static Function<String, String> system() {
        return withFallback(System::getenv, isWindows() ? UserEnvironment::readRegistry : name -> null);
    }

    static Function<String, String> withFallback(Function<String, String> environment, Registry registry) {
        return name -> {
            String value = environment.apply(name);
            if (value != null && !value.trim().isEmpty()) {
                return value;
            }
            if (name == null || !name.matches("[A-Za-z0-9_]{1,64}")) {
                return value;
            }
            String stored = CACHE.computeIfAbsent(name, key -> {
                String read = registry.read(key);
                return read == null ? "" : read;
            });
            return stored.isEmpty() ? value : stored;
        };
    }

    static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows");
    }

    /** The value of {@code name} under {@code HKCU\Environment}, or null; never throws, never logs the value. */
    static String readRegistry(String name) {
        Process process = null;
        try {
            process = new ProcessBuilder("reg", "query", "HKCU\\Environment", "/v", name)
                    .redirectErrorStream(true).start();
            process.getOutputStream().close();
            byte[] output = readAll(process.getInputStream());
            if (!process.waitFor(5, TimeUnit.SECONDS) || process.exitValue() != 0) {
                return null;
            }
            return parse(new String(output, Charset.defaultCharset()), name);
        } catch (IOException | RuntimeException failed) {
            return null;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return null;
        } finally {
            if (process != null) {
                process.destroy();
            }
        }
    }

    /** The value from {@code reg query} output ("    NAME    REG_SZ    value"), or null. */
    static String parse(String output, String name) {
        for (String line : output.split("\\r?\\n")) {
            String trimmed = line.trim();
            String[] parts = trimmed.split("\\s+", 3);
            if (parts.length == 3 && parts[0].equalsIgnoreCase(name) && parts[1].startsWith("REG_")) {
                String value = parts[2].trim();
                return value.isEmpty() ? null : value;
            }
        }
        return null;
    }

    private static byte[] readAll(InputStream in) throws IOException {
        try (InputStream stream = in) {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[1024];
            int n;
            while ((n = stream.read(chunk)) > 0 && buffer.size() < 65536) {
                buffer.write(chunk, 0, n);
            }
            return buffer.toByteArray();
        }
    }

    /** Forgets the stored values read so far (tests). */
    static void clearCache() {
        CACHE.clear();
    }
}
