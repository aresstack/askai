package com.aresstack.askai.modelport;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Properties;
import java.util.TreeMap;

/**
 * Persists {@link ModelProviderSettings} in their own properties file next to the model-port settings
 * ({@code model-provider.properties}); the API key is stored encrypted ({@link ApiKeyVault}, key file
 * {@code model-provider.key}). Reads are cached by file timestamp, so the port asks on every call and a save in the
 * settings panel applies to the next call. The API key is read only when a request needs it and never logged.
 */
public final class ModelProviderSettingsRepository {

    static final String FILE_NAME = "model-provider.properties";
    static final String KEY_FILE_NAME = "model-provider.key";

    private static final String PROVIDER = "provider";
    private static final String API_BASE_URL = "openai.baseUrl";
    private static final String API_KEY = "openai.apiKey";
    private static final String API_CAPACITY = "openai.capacity.default";
    private static final String API_SLOT = "openai.slot.";
    private static final String API_SLOT_MODEL_SUFFIX = ".model";
    private static final String API_CONTEXT = "openai.contextTokens.default";
    private static final String API_MODEL = "openai.model.";
    private static final String API_MODEL_CONTEXT_SUFFIX = ".contextTokens";
    private static final String CONNECT_TIMEOUT = "openai.connectTimeoutSeconds";
    private static final String READ_TIMEOUT = "openai.readTimeoutSeconds";
    private static final String RETRIES = "openai.retries";
    private static final String KEEPASS_ENTRY = "openai.keePassEntry";
    private static final String API_ROLE = "openai.role.";
    private static final String OR_BASE_URL = "openrouter.baseUrl";
    private static final String OR_KEY = "openrouter.apiKey";
    private static final String OR_CAPACITY = "openrouter.capacity";
    private static final String OR_SLOT = "openrouter.slot.";
    private static final String OR_MAP = "openrouter.map.";
    private static final String OR_QUANTIZATIONS = "openrouter.provider.quantizations";
    private static final String OR_ORDER = "openrouter.provider.order";
    private static final String OR_FALLBACKS = "openrouter.provider.allowFallbacks";
    private static final String OR_CONTEXT = "openrouter.contextTokens";
    /** The keys read as they are; the prefixed per-slot, per-role, per-model and map keys are matched apart. */
    private static final Set<String> PLAIN_KEYS = new HashSet<String>(Arrays.asList(PROVIDER, API_BASE_URL, API_KEY,
            API_CAPACITY, API_CONTEXT, CONNECT_TIMEOUT, READ_TIMEOUT, RETRIES, KEEPASS_ENTRY, OR_BASE_URL, OR_KEY,
            OR_CAPACITY, OR_QUANTIZATIONS, OR_ORDER, OR_FALLBACKS, OR_CONTEXT));
    private static final String CONTEXT_KEYS_HINT = " (context keys: " + API_CONTEXT + " and " + API_MODEL + "<model>"
            + API_MODEL_CONTEXT_SUFFIX + " for the OpenAI-compatible API, " + OR_CONTEXT + " for OpenRouter)";

    private static ModelProviderSettingsRepository shared;

    private final File file;
    private final ApiKeyVault vault;
    private final java.util.function.Function<String, String> environment;
    private long cachedStamp = Long.MIN_VALUE;
    private ModelProviderSettings cached;
    private List<String> problems = Collections.emptyList();

    public ModelProviderSettingsRepository(File file) {
        this(file, new ApiKeyVault(new File(file.getAbsoluteFile().getParentFile(), KEY_FILE_NAME)),
                UserEnvironment.system()); // a Windows user variable set after AskAI started counts too
    }

    /** @param environment reads an environment variable (a seam for tests) */
    ModelProviderSettingsRepository(File file, ApiKeyVault vault,
                                    java.util.function.Function<String, String> environment) {
        if (file == null || vault == null) {
            throw new IllegalArgumentException("file and vault must not be null");
        }
        this.file = file;
        this.vault = vault;
        this.environment = environment == null ? name -> null : environment;
    }

    /** The shared repository in the AskAI configuration directory, next to {@code model-port.properties}. */
    public static synchronized ModelProviderSettingsRepository inConfigurationDirectory() {
        if (shared == null) {
            String appData = System.getenv("APPDATA");
            File directory = appData != null && appData.trim().length() > 0
                    ? new File(appData, ".askai")
                    : new File(System.getProperty("user.home"), ".askai");
            shared = new ModelProviderSettingsRepository(new File(directory, FILE_NAME));
        }
        return shared;
    }

    public File getFile() {
        return file;
    }

    /** The current settings; defaults (Ollama) when the file is absent or unreadable. Never throws. */
    public synchronized ModelProviderSettings load() {
        long stamp = file.isFile() ? file.lastModified() ^ file.length() : -1L;
        if (cached != null && stamp == cachedStamp) {
            return cached;
        }
        List<String> found = new ArrayList<String>();
        ModelProviderSettings loaded = stamp == -1L ? ModelProviderSettings.defaults() : read(found);
        problems = Collections.unmodifiableList(found);
        for (String problem : found) {
            System.err.println("[model-port] " + file.getName() + ": " + problem);
        }
        cached = loaded;
        cachedStamp = stamp;
        return loaded;
    }

    /**
     * What the provider file holds that does not take effect: unknown keys, numbers that are not whole numbers (their
     * default applies) and a context set for the other API than the chosen one. Empty when all is read as written.
     * Each entry names keys and numbers only, never the value of a key that could hold a secret. The same lines go
     * to the log once per change of the file.
     */
    public synchronized List<String> problems() {
        load();
        return problems;
    }

    /**
     * The context (tokens) the port plans a research call with under the chosen provider, and where it comes from;
     * for Ollama it is set per model on the model-port page.
     */
    public static String effectiveContext(ModelProviderSettings settings) {
        return effectiveContext(settings.getProvider(), settings.getApiContextTokens(),
                settings.getApiModelContextTokens().size(), settings.getOpenRouter().getContextTokens());
    }

    /** As {@link #effectiveContext(ModelProviderSettings)}, for values not saved yet (the settings page). */
    public static String effectiveContext(ModelProviderKind provider, int apiContext, int apiModelsWithOwnContext,
                                          int openRouterContext) {
        switch (provider) {
            case OPENROUTER:
                return openRouterContext + " tokens per OpenRouter model (" + OR_CONTEXT + ")";
            case OPENAI_COMPATIBLE:
                return apiContext + " tokens per API model (" + API_CONTEXT + ")"
                        + (apiModelsWithOwnContext == 0 ? ""
                        : ", " + apiModelsWithOwnContext + " model(s) with their own value");
            default:
                return "set per model on the Ollama model page (num_ctx)";
        }
    }

    public synchronized void save(ModelProviderSettings settings) throws IOException {
        Properties properties = new Properties();
        properties.setProperty(PROVIDER, settings.getProvider().key());
        properties.setProperty(API_BASE_URL, settings.getApiBaseUrl());
        if (settings.hasStoredApiKey()) {
            properties.setProperty(API_KEY, settings.getEncryptedApiKey());
        }
        properties.setProperty(API_CAPACITY, String.valueOf(settings.getApiCapacity()));
        for (Map.Entry<String, String> entry : settings.getApiSlotModels().entrySet()) {
            properties.setProperty(API_SLOT + entry.getKey() + API_SLOT_MODEL_SUFFIX, entry.getValue());
        }
        properties.setProperty(API_CONTEXT, String.valueOf(settings.getApiContextTokens()));
        for (Map.Entry<String, Integer> entry : settings.getApiModelContextTokens().entrySet()) {
            properties.setProperty(API_MODEL + entry.getKey() + API_MODEL_CONTEXT_SUFFIX,
                    String.valueOf(entry.getValue()));
        }
        properties.setProperty(CONNECT_TIMEOUT, String.valueOf(settings.getConnectTimeoutSeconds()));
        properties.setProperty(READ_TIMEOUT, String.valueOf(settings.getReadTimeoutSeconds()));
        properties.setProperty(RETRIES, String.valueOf(settings.getRetries()));
        if (settings.usesKeePass()) {
            properties.setProperty(KEEPASS_ENTRY, settings.getKeePassEntry());
        }
        for (Map.Entry<String, String> entry : settings.getApiRoleModels().entrySet()) {
            properties.setProperty(API_ROLE + entry.getKey() + API_SLOT_MODEL_SUFFIX, entry.getValue());
        }
        OpenRouterSettings openRouter = settings.getOpenRouter();
        properties.setProperty(OR_BASE_URL, openRouter.getBaseUrl());
        if (openRouter.hasStoredKey()) {
            properties.setProperty(OR_KEY, openRouter.getEncryptedKey());
        }
        properties.setProperty(OR_CAPACITY, String.valueOf(openRouter.getCapacity()));
        for (Map.Entry<String, String> entry : openRouter.getSlotModels().entrySet()) {
            properties.setProperty(OR_SLOT + entry.getKey() + API_SLOT_MODEL_SUFFIX, entry.getValue());
        }
        for (Map.Entry<String, String> entry : openRouter.getModelMap().entrySet()) {
            properties.setProperty(OR_MAP + entry.getKey(), entry.getValue());
        }
        properties.setProperty(OR_QUANTIZATIONS, String.join(",", openRouter.getQuantizations()));
        properties.setProperty(OR_ORDER, String.join(",", openRouter.getProviderOrder()));
        properties.setProperty(OR_FALLBACKS, String.valueOf(openRouter.isAllowFallbacks()));
        properties.setProperty(OR_CONTEXT, String.valueOf(openRouter.getContextTokens()));
        File directory = file.getAbsoluteFile().getParentFile();
        if (directory != null && !directory.isDirectory() && !directory.mkdirs()) {
            throw new IOException("could not create " + directory);
        }
        Writer out = new OutputStreamWriter(new FileOutputStream(file), StandardCharsets.UTF_8);
        try {
            properties.store(out, "AskAI model provider: Ollama, an OpenAI-compatible API or OpenRouter (API keys "
                    + "are encrypted)");
        } finally {
            out.close();
        }
        cached = null;
    }

    /** Reads the API key of a KeePass entry (its password); the caller clears the array. */
    public interface KeePassKeys {
        /** @throws IOException when KeePass cannot give the key (the message names no part of it) */
        char[] apiKey(String entry) throws IOException;
    }

    private volatile KeePassKeys keePass;

    /** Lets {@link #apiKey()} read the key from KeePass when the settings name an entry; null = no KeePass. */
    public void useKeePass(KeePassKeys keys) {
        this.keePass = keys;
    }

    /** Encrypts and stores a typed API key with the current settings. The caller clears {@code key}. */
    public synchronized void storeApiKey(char[] key) throws IOException {
        save(load().withEncryptedApiKey(vault.encrypt(key)));
    }

    /** Removes the stored API key. */
    public synchronized void removeApiKey() throws IOException {
        save(load().withEncryptedApiKey(""));
    }

    /** Encrypts and stores a typed OpenRouter key with the current settings. The caller clears {@code key}. */
    public synchronized void storeOpenRouterKey(char[] key) throws IOException {
        ModelProviderSettings current = load();
        save(current.withOpenRouter(current.getOpenRouter().withEncryptedKey(vault.encrypt(key))));
    }

    /** Removes the stored OpenRouter key (the environment variable is read again). */
    public synchronized void removeOpenRouterKey() throws IOException {
        ModelProviderSettings current = load();
        save(current.withOpenRouter(current.getOpenRouter().withEncryptedKey("")));
    }

    /**
     * The OpenRouter key for one request: the stored one, else the environment variable
     * {@value OpenRouterModels#KEY_ENVIRONMENT_VARIABLE}, else {@value OpenRouterModels#KEY_ENVIRONMENT_VARIABLE_ALTERNATIVE};
     * null when none is set. The caller clears the array after use.
     *
     * @throws IOException when a stored key cannot be decrypted (the message names no part of it)
     */
    public char[] openRouterKey() throws IOException {
        OpenRouterSettings settings = load().getOpenRouter();
        if (settings.hasStoredKey()) {
            return vault.decrypt(settings.getEncryptedKey());
        }
        for (String name : new String[]{OpenRouterModels.KEY_ENVIRONMENT_VARIABLE,
                OpenRouterModels.KEY_ENVIRONMENT_VARIABLE_ALTERNATIVE}) {
            String value = environment.apply(name);
            if (value != null && !value.trim().isEmpty()) {
                return value.trim().toCharArray();
            }
        }
        return null;
    }

    /** Whether an OpenRouter key is at hand (stored or in the environment), without reading a stored one. */
    public boolean hasOpenRouterKey() {
        if (load().getOpenRouter().hasStoredKey()) {
            return true;
        }
        for (String name : new String[]{OpenRouterModels.KEY_ENVIRONMENT_VARIABLE,
                OpenRouterModels.KEY_ENVIRONMENT_VARIABLE_ALTERNATIVE}) {
            String value = environment.apply(name);
            if (value != null && !value.trim().isEmpty()) {
                return true;
            }
        }
        return false;
    }

    /**
     * The API key for one request: the stored one, else the environment variable
     * {@value ModelProviderSettings#API_KEY_ENVIRONMENT_VARIABLE}; null when neither is set. The caller clears the
     * array after use.
     *
     * @throws IOException when a stored key cannot be decrypted (the message names no part of it)
     */
    public char[] apiKey() throws IOException {
        ModelProviderSettings settings = load();
        if (settings.usesKeePass()) {
            KeePassKeys keys = keePass;
            if (keys == null) {
                throw new IOException("the API key is to come from KeePass, but KeePass is not available here");
            }
            return keys.apiKey(settings.getKeePassEntry());
        }
        if (settings.hasStoredApiKey()) {
            return vault.decrypt(settings.getEncryptedApiKey());
        }
        String fromEnvironment = environment.apply(ModelProviderSettings.API_KEY_ENVIRONMENT_VARIABLE);
        return fromEnvironment == null || fromEnvironment.trim().isEmpty() ? null
                : fromEnvironment.trim().toCharArray();
    }

    private ModelProviderSettings read(List<String> problems) {
        Properties properties = new Properties();
        try {
            Reader in = new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8);
            try {
                properties.load(in);
            } finally {
                in.close();
            }
        } catch (IOException unreadable) {
            System.err.println("[model-port] provider settings unreadable, using Ollama: " + unreadable.getMessage());
            return ModelProviderSettings.defaults();
        }
        Map<String, String> slotModels = new LinkedHashMap<String, String>();
        Map<String, Integer> contexts = new LinkedHashMap<String, Integer>();
        Map<String, String> roleModels = new LinkedHashMap<String, String>();
        Map<String, String> openRouterSlots = new LinkedHashMap<String, String>();
        Map<String, String> openRouterMap = new LinkedHashMap<String, String>();
        for (String key : new TreeMap<Object, Object>(properties).keySet().toArray(new String[0])) {
            String value = properties.getProperty(key, "").trim();
            if (key.startsWith(API_SLOT) && key.endsWith(API_SLOT_MODEL_SUFFIX)) {
                slotModels.put(key.substring(API_SLOT.length(), key.length() - API_SLOT_MODEL_SUFFIX.length()),
                        value);
            } else if (key.startsWith(API_ROLE) && key.endsWith(API_SLOT_MODEL_SUFFIX)) {
                roleModels.put(key.substring(API_ROLE.length(), key.length() - API_SLOT_MODEL_SUFFIX.length()),
                        value);
            } else if (key.startsWith(OR_SLOT) && key.endsWith(API_SLOT_MODEL_SUFFIX)) {
                openRouterSlots.put(key.substring(OR_SLOT.length(), key.length() - API_SLOT_MODEL_SUFFIX.length()),
                        value);
            } else if (key.startsWith(OR_MAP)) {
                openRouterMap.put(key.substring(OR_MAP.length()), value);
            } else if (key.startsWith(API_MODEL) && key.endsWith(API_MODEL_CONTEXT_SUFFIX)) {
                contexts.put(key.substring(API_MODEL.length(), key.length() - API_MODEL_CONTEXT_SUFFIX.length()),
                        number(properties, key, 0, problems));
            } else if (!PLAIN_KEYS.contains(key)) {
                problems.add("unknown key \"" + shownKey(key) + "\" is ignored"
                        + (key.toLowerCase(java.util.Locale.ROOT).contains("context") ? CONTEXT_KEYS_HINT : ""));
            }
        }
        String providerValue = properties.getProperty(PROVIDER);
        ModelProviderKind kind = ModelProviderKind.fromKey(providerValue);
        if (providerValue != null && !kind.key().equals(providerValue.trim().toLowerCase(java.util.Locale.ROOT))) {
            problems.add("unknown provider \"" + providerValue.trim() + "\": Ollama is used");
        }
        int apiContext = number(properties, API_CONTEXT, ModelProviderSettings.DEFAULT_API_CONTEXT_TOKENS, problems);
        int openRouterContext = number(properties, OR_CONTEXT, OpenRouterSettings.DEFAULT_CONTEXT_TOKENS, problems);
        // AskAI writes both context keys; only a value someone set (not the default) that differs is worth a word
        if (kind == ModelProviderKind.OPENROUTER && apiContext != ModelProviderSettings.DEFAULT_API_CONTEXT_TOKENS
                && apiContext != openRouterContext) {
            problems.add(API_CONTEXT + " = " + apiContext + " applies to the OpenAI-compatible API only; OpenRouter "
                    + "plans with " + OR_CONTEXT + " = " + openRouterContext);
        }
        if (kind == ModelProviderKind.OPENAI_COMPATIBLE
                && openRouterContext != OpenRouterSettings.DEFAULT_CONTEXT_TOKENS && apiContext != openRouterContext) {
            problems.add(OR_CONTEXT + " = " + openRouterContext + " applies to OpenRouter only; the API plans with "
                    + API_CONTEXT + " = " + apiContext);
        }
        return new ModelProviderSettings(kind,
                properties.getProperty(API_BASE_URL, ""), properties.getProperty(API_KEY, ""),
                number(properties, API_CAPACITY, ModelProviderSettings.DEFAULT_API_CAPACITY, problems),
                slotModels, apiContext, contexts,
                number(properties, CONNECT_TIMEOUT, ModelProviderSettings.DEFAULT_CONNECT_TIMEOUT_SECONDS, problems),
                number(properties, READ_TIMEOUT, ModelProviderSettings.DEFAULT_READ_TIMEOUT_SECONDS, problems),
                number(properties, RETRIES, ModelProviderSettings.DEFAULT_RETRIES, problems),
                properties.getProperty(KEEPASS_ENTRY, ""), roleModels,
                new OpenRouterSettings(properties.getProperty(OR_BASE_URL, OpenRouterModels.BASE_URL),
                        properties.getProperty(OR_KEY, ""),
                        number(properties, OR_CAPACITY, OpenRouterSettings.DEFAULT_CAPACITY, problems),
                        openRouterSlots, openRouterMap,
                        OpenRouterSettings.parseList(properties.getProperty(OR_QUANTIZATIONS, "")),
                        OpenRouterSettings.parseList(properties.getProperty(OR_ORDER, "")),
                        !"false".equalsIgnoreCase(properties.getProperty(OR_FALLBACKS, "true").trim()),
                        openRouterContext));
    }

    /**
     * A key as the log and the settings show it: a dotted settings name as it is, anything else (a pasted line
     * without "=", which could be a key itself) cut to its first characters.
     */
    static String shownKey(String key) {
        if (key.length() <= 80 && key.matches("[A-Za-z][A-Za-z0-9_-]*(\\.[A-Za-z0-9_:/+-]+)+")) {
            return key;
        }
        return key.substring(0, Math.min(3, key.length())) + "... (" + key.length() + " characters)";
    }

    /** A whole number from the file; a value that is none is reported (by key only) and {@code fallback} used. */
    private static int number(Properties properties, String key, int fallback, List<String> problems) {
        String value = properties.getProperty(key);
        if (value == null) {
            return fallback;
        }
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException invalid) {
            problems.add("\"" + key + "\" is not a whole number: " + fallback + " is used");
            return fallback;
        }
    }
}
