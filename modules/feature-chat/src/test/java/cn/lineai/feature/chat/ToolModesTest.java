package cn.lineai.feature.chat;

import java.util.HashMap;
import java.util.Map;

import org.json.JSONObject;

import cn.lineai.core.model.ChatMode;
import cn.lineai.data.api.SettingsStore;
import cn.lineai.tool.api.Tool;
import cn.lineai.tool.api.ToolContext;
import cn.lineai.tool.api.ToolKind;
import cn.lineai.tool.api.ToolResult;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class ToolModesTest {

    private final Map<String, String> values = new HashMap<>();

    private SettingsStore settings() {
        return new SettingsStore() {
            public String get(String key, String fallback) {
                return values.containsKey(key) ? values.get(key) : fallback;
            }
            public int getInt(String key, int fallback) {
                String value = values.get(key);
                if (value == null) return fallback;
                try {
                    return Integer.parseInt(value);
                } catch (NumberFormatException error) {
                    return fallback;
                }
            }
            public void put(String key, String value) { values.put(key, value); }
            public void remove(String key) { values.remove(key); }
            public void invalidate() { }
            public Map<String, String> all() { return values; }
        };
    }

    private Tool tool(String name, boolean mutating) {
        return new Tool() {
            public String name() { return name; }
            public String description() { return name; }
            public String parametersJson() { return "{}"; }
            public boolean mutating() { return mutating; }
            public ToolResult execute(ToolContext context, JSONObject arguments) {
                return ToolResult.success("", "");
            }
        };
    }

    private Tool phone(String name) {
        return new Tool() {
            public String name() { return name; }
            public String description() { return name; }
            public String parametersJson() { return "{}"; }
            public boolean mutating() { return true; }
            public ToolKind kind() { return ToolKind.PHONE; }
            public ToolResult execute(ToolContext context, JSONObject arguments) {
                return ToolResult.success("", "");
            }
        };
    }

    @Test public void normalizesUnknownModesToConfirm() {
        assertEquals(ToolModes.CONFIRM, ToolModes.normalize(null));
        assertEquals(ToolModes.CONFIRM, ToolModes.normalize("nonsense"));
        assertEquals(ToolModes.AUTO, ToolModes.normalize("auto"));
    }

    @Test public void legacySingleModeMigratesToSwitches() {
        values.put(ToolModes.CHAT_MODE_KEY, ChatMode.PLAN);
        SettingsStore settings = settings();
        assertTrue(ToolModes.planEnabled(settings));
        assertFalse(ToolModes.chatEnabled(settings));
        assertFalse(ToolModes.controlEnabled(settings));
        assertEquals("plan", ToolModes.summary(settings));
    }

    @Test public void switchesCombineInsteadOfReplacingEachOther() {
        SettingsStore settings = settings();
        ToolModes.setSwitch(settings, ToolModes.MODE_CHAT_KEY, true);
        ToolModes.setSwitch(settings, ToolModes.MODE_PLAN_KEY, true);
        assertTrue(ToolModes.chatEnabled(settings));
        assertTrue(ToolModes.planEnabled(settings));
        assertEquals("chat, plan", ToolModes.summary(settings));
    }

    @Test public void readOnlyPermissionRulesOutPhoneControl() {
        SettingsStore settings = settings();
        ToolModes.setSwitch(settings, ToolModes.MODE_CONTROL_KEY, true);
        assertTrue(ToolModes.controlEnabled(settings));
        ToolModes.setMode(settings, ToolModes.READONLY);
        assertFalse(ToolModes.controlEnabled(settings));
        assertEquals("false", values.get(ToolModes.MODE_CONTROL_KEY));
    }

    @Test public void enablingControlWhileReadOnlyRestoresConfirmation() {
        SettingsStore settings = settings();
        ToolModes.setMode(settings, ToolModes.READONLY);
        ToolModes.setSwitch(settings, ToolModes.MODE_CONTROL_KEY, true);
        assertEquals(ToolModes.CONFIRM, ToolModes.mode(settings));
        assertTrue(ToolModes.controlEnabled(settings));
    }

    @Test public void chatSwitchRefusesMutatingCalls() {
        SettingsStore settings = settings();
        ToolModes.setSwitch(settings, ToolModes.MODE_CHAT_KEY, true);
        assertNotNull(ToolModes.denyReason(settings, tool("write_file", true)));
        assertNull(ToolModes.denyReason(settings, tool("read_file", false)));
    }

    @Test public void phoneToolsNeedTheControlSwitch() {
        SettingsStore settings = settings();
        assertNotNull(ToolModes.denyReason(settings, phone("phone_click")));
        ToolModes.setSwitch(settings, ToolModes.MODE_CONTROL_KEY, true);
        assertNull(ToolModes.denyReason(settings, phone("phone_click")));
        assertNull(ToolModes.denyReason(settings, tool("write_file", true)));
    }

    @Test public void chatSwitchKeepsPhoneControlUsable() {
        SettingsStore settings = settings();
        ToolModes.setSwitch(settings, ToolModes.MODE_CHAT_KEY, true);
        ToolModes.setSwitch(settings, ToolModes.MODE_CONTROL_KEY, true);
        assertNull(ToolModes.denyReason(settings, phone("phone_click")));
        assertNotNull(ToolModes.denyReason(settings, tool("write_file", true)));
    }

    @Test public void readOnlyPermissionRefusesMutatingCalls() {
        SettingsStore settings = settings();
        ToolModes.setMode(settings, ToolModes.READONLY);
        assertNotNull(ToolModes.denyReason(settings, tool("write_file", true)));
        assertNull(ToolModes.denyReason(settings, tool("read_file", false)));
    }

    @Test public void slashCommandsToggleTheSameSwitches() {
        SettingsStore settings = settings();
        ToolModes.applyModeCommand(settings, ChatMode.PLAN);
        assertTrue(ToolModes.planEnabled(settings));
        ToolModes.applyModeCommand(settings, ChatMode.PLAN);
        assertFalse(ToolModes.planEnabled(settings));
        ToolModes.applyModeCommand(settings, ChatMode.CHAT);
        ToolModes.applyModeCommand(settings, ChatMode.PLAN);
        ToolModes.applyModeCommand(settings, ChatMode.AGENT);
        assertFalse(ToolModes.chatEnabled(settings));
        assertFalse(ToolModes.planEnabled(settings));
        assertFalse(ToolModes.controlEnabled(settings));
    }
}
