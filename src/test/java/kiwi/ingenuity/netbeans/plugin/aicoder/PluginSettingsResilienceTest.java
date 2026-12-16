package kiwi.ingenuity.netbeans.plugin.aicoder;

import java.lang.reflect.Field;
import java.util.prefs.Preferences;
import kiwi.ingenuity.netbeans.plugin.aicoder.testutil.MemoryPreferences;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import org.junit.jupiter.api.Test;

/**
 * Settings access must never throw, even when NetBeans' preference storage is unavailable (e.g. a run/dev harness
 * without the required --add-opens, where NbPreferences' lazy Repository init fails). The MCP server calls
 * isDebugJson() on its request threads, so a throw there breaks request handling and spams the IDE log.
 */
class PluginSettingsResilienceTest {

    @Test
    void removedLastSessionAiTypeIsTreatedAsAbsent() throws Exception {
        Field field = PluginSettings.class.getDeclaredField("cachedPrefs");
        field.setAccessible(true);
        Object previous = field.get(null);
        Preferences preferences = MemoryPreferences.create();
        try {
            field.set(null, preferences);
            for (String type : new String[]{"ollama_local", "OLLAMA_LOCAL", "unknown_backend"}) {
                preferences.put(PluginSettingsKeyEnum.LAST_SESSION_AI_TYPE.key(), type);
                assertNull(assertDoesNotThrow(PluginSettings::getLastSessionAiType));
                assertNull(PluginSettings.getLastSessionAiType());
            }
        }
        finally {
            field.set(null, previous);
        }
    }

    @Test
    void isDebugJson_neverThrows_andDefaultsFalse() {
        // In the unit-test JVM there is no NetBeans runtime, so NbPreferences
        // cannot initialise — exercising the resilient fallback path.
        assertDoesNotThrow(() -> {
            boolean v = PluginSettings.isDebugJson();
            assertFalse(v, "should default to false when prefs unavailable");
            assertEquals(PluginSettingsKeyEnum.DEBUG_JSON.defaultBoolean(), v);
        });
    }

    @Test
    void getHookServerPort_neverThrows_andReturnsDefault() {
        assertDoesNotThrow(() -> {
            int port = PluginSettings.getHookServerPort();
            assertEquals(PluginSettingsKeyEnum.MCP_SERVER_PORT.defaultInt(), port);
        });
    }

    @Test
    void isSaveSessionOnCloseIfTicked_neverThrows_andDefaultsFalse() {
        assertDoesNotThrow(() -> {
            boolean v = PluginSettings.isSaveSessionOnCloseIfTicked();
            assertFalse(v, "should default to false when prefs unavailable");
            assertEquals(PluginSettingsKeyEnum.SAVE_SESSION_ON_CLOSE_IF_TICKED.defaultBoolean(), v);
        });
    }
}
