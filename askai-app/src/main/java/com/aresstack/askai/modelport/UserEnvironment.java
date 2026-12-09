package com.aresstack.askai.modelport;

import java.io.File;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/**
 * Environment variables for API keys, including a Windows user variable set after the process (or the IDE or Gradle
 * daemon that started it) began: Windows hands a process the environment of its parent at start, so
 * {@link System#getenv} misses a variable the user added later in the system settings. When it does, the user's
 * stored value is read from {@code HKCU\Environment} ({@code reg query}, at most 5 s) and, once found, kept for the
 * process; a miss is believed for 30 s only, so a variable set later is found without a restart. The value is never logged.
 */
public final class UserEnvironment {

    /** Reads a value from the user's stored variables; a seam for tests. */
    interface Registry {
        String read(String name);
    }

    private static final Map<String, String> CACHE = new ConcurrentHashMap<String, String>();
    private static final Map<String, Long> MISSES = new ConcurrentHashMap<String, Long>();
    /** How long a miss is believed before the stored variables are asked again. */
    static final long MISS_RETRY_MILLIS = 30_000L;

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
            String stored = CACHE.get(name);
            if (stored == null) {
                Long missed = MISSES.get(name);
                if (missed != null && System.currentTimeMillis() - missed < MISS_RETRY_MILLIS) {
                    return value; // asked a moment ago: no new process for every call
                }
                stored = registry.read(name); // outside any lock: a slow reg blocks only this caller
                if (stored == null || stored.trim().isEmpty()) {
                    MISSES.put(name, System.currentTimeMillis()); // asked again after a while, so a later set counts
                    return value;
                }
                CACHE.putIfAbsent(name, stored);
            }
            return stored;
        };
    }

    static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows");
    }

    /** The value of {@code name} under {@code HKCU\Environment}, or null; never throws, never logs the value. */
    static String readRegistry(String name) {
        Process process = null;
        File output = null;
        try {
            output = File.createTempFile("askai-reg", ".txt");
            process = new ProcessBuilder("reg", "query", "HKCU\\Environment", "/v", name)
                    .redirectErrorStream(true).redirectOutput(output).start();
            process.getOutputStream().close();
            if (!process.waitFor(5, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return null;
            }
            if (process.exitValue() != 0) {
                return null;
            }
            byte[] bytes = Files.readAllBytes(output.toPath());
            return parse(new String(bytes, 0, Math.min(bytes.length, 65536), Charset.defaultCharset()), name);
        } catch (IOException | RuntimeException failed) {
            return null;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return null;
        } finally {
            if (process != null) {
                process.destroy();
            }
            if (output != null && !output.delete()) {
                output.deleteOnExit();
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

    /** Forgets the stored values read so far (tests). */
    static void clearCache() {
        CACHE.clear();
        MISSES.clear();
    }
}
