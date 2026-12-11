package com.aresstack.askai.research.host;

import com.aresstack.askai.plugin.api.service.WorkspaceStateStore;
import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Package C: the reading order by source kind is a stored setting, on by default. */
public class ResearchRuntimeSettingsKindOrderTest {

    private static final class MemoryStore implements WorkspaceStateStore {
        final Map<String, String> values = new HashMap<String, String>();

        public String get(String key, String defaultValue) {
            return values.containsKey(key) ? values.get(key) : defaultValue;
        }

        public boolean getBoolean(String key, boolean defaultValue) {
            return values.containsKey(key) ? Boolean.parseBoolean(values.get(key)) : defaultValue;
        }

        public int getInt(String key, int defaultValue) {
            return values.containsKey(key) ? Integer.parseInt(values.get(key)) : defaultValue;
        }

        public void put(String key, String value) {
            values.put(key, value);
        }

        public void putBoolean(String key, boolean value) {
            values.put(key, String.valueOf(value));
        }

        public void putInt(String key, int value) {
            values.put(key, String.valueOf(value));
        }
    }

    @Test
    public void theKindOrderIsOnByDefault() {
        assertTrue(ResearchRuntimeSettings.loadSearchKindOrder(new MemoryStore()));
        assertTrue(ResearchRuntimeSettings.loadSearchKindOrder(null));
    }

    @Test
    public void theKindOrderCanBeSwitchedOff() {
        MemoryStore store = new MemoryStore();
        ResearchRuntimeSettings.saveSearchKindOrder(store, false);
        assertFalse(ResearchRuntimeSettings.loadSearchKindOrder(store));
        assertTrue(store.values.containsKey(ResearchRuntimeSettings.KEY_SEARCH_KIND_ORDER));
        ResearchRuntimeSettings.saveSearchKindOrder(store, true);
        assertTrue(ResearchRuntimeSettings.loadSearchKindOrder(store));
    }
}
