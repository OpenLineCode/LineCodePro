package cn.lineai.feature.chat;

import cn.lineai.core.model.ChatMode;
import cn.lineai.core.model.ModelConfig;
import cn.lineai.data.api.SettingsStore;
import cn.lineai.tool.api.Tool;
import cn.lineai.tool.api.ToolKind;
import cn.lineai.tool.api.ToolRegistry;

/**
 * Session switches and the tool permission mode.
 *
 * <p>Session behaviour is a set of independent switches (chat, plan, phone control) rather than a
 * single exclusive choice. The permission mode stays exclusive and still decides whether mutating
 * tools execute directly, after confirmation, or not at all; read-only permission rules out the
 * phone-control switch because device actions always mutate state.</p>
 *
 * <p>None of these values is rendered into the system prompt. They travel as a context message,
 * and the tool catalog keeps every declaration on every request: a switch only changes what the
 * admission gate allows, never the shape of the request.</p>
 */
public final class ToolModes {

    /** Settings key of the permission mode (auto/confirm/readonly). */
    public static final String KEY = "tools.permissionMode";
    /** Permission mode: run every tool without asking. */
    public static final String AUTO = "auto";
    /** Permission mode: ask before mutating tools (the default). */
    public static final String CONFIRM = "confirm";
    /** Permission mode: mutating tools are refused at execution. */
    public static final String READONLY = "readonly";

    /** Legacy single-choice chat mode; migrated into the three switches on first read. */
    public static final String CHAT_MODE_KEY = "chat.mode";

    /** Switch: answer without mutating the workspace. */
    public static final String MODE_CHAT_KEY = "chat.mode.chat";
    /** Switch: plan before acting, without mutating the workspace. */
    public static final String MODE_PLAN_KEY = "chat.mode.plan";
    /** Switch: allow phone-control tools. */
    public static final String MODE_CONTROL_KEY = "chat.mode.control";
    /** Marker recording that the legacy single value was already migrated. */
    static final String MODE_MIGRATED_KEY = "chat.mode.migrated";

    /** Static utility; not instantiable. */
    private ToolModes() {
    }

    /** Current normalized permission mode; confirm is the default. */
    public static String mode(SettingsStore settings) {
        return normalize(settings.get(KEY, CONFIRM));
    }

    /** Persists a normalized permission mode; read-only always clears the phone switch. */
    public static void setMode(SettingsStore settings, String mode) {
        String normalized = normalize(mode);
        settings.put(KEY, normalized);
        if (READONLY.equals(normalized)) {
            settings.put(MODE_CONTROL_KEY, "false");
        }
    }

    /** Maps unknown values to {@link #CONFIRM}; only auto/confirm/readonly are recognized. */
    public static String normalize(String mode) {
        if (AUTO.equals(mode) || READONLY.equals(mode)) return mode;
        return CONFIRM;
    }

    /** True when the chat switch is on: answer without mutating the workspace. */
    public static boolean chatEnabled(SettingsStore settings) {
        ensureMigrated(settings);
        return "true".equals(settings.get(MODE_CHAT_KEY, "false"));
    }

    /** True when the plan switch is on: plan first, still without mutating the workspace. */
    public static boolean planEnabled(SettingsStore settings) {
        ensureMigrated(settings);
        return "true".equals(settings.get(MODE_PLAN_KEY, "false"));
    }

    /** True when the phone-control switch is on and the permission mode allows it. */
    public static boolean controlEnabled(SettingsStore settings) {
        ensureMigrated(settings);
        if (READONLY.equals(mode(settings))) return false;
        return "true".equals(settings.get(MODE_CONTROL_KEY, "false"));
    }

    /**
     * True when either read-only switch is on.
     *
     * <p>Both switches forbid workspace mutation; they differ only in the answer style the context
     * message asks for, so execution treats them identically.</p>
     *
     * @param settings settings store holding the switches
     * @return true when mutating workspace tools must be refused
     */
    public static boolean workspaceLocked(SettingsStore settings) {
        return chatEnabled(settings) || planEnabled(settings);
    }

    /** Persists one switch; enabling phone control never overrides a read-only permission. */
    public static void setSwitch(SettingsStore settings, String key, boolean enabled) {
        ensureMigrated(settings);
        if (MODE_CONTROL_KEY.equals(key) && enabled && READONLY.equals(mode(settings))) {
            settings.put(KEY, CONFIRM);
        }
        settings.put(key, enabled ? "true" : "false");
    }

    /** Human-readable summary of the enabled switches, used by state and the context message. */
    public static String summary(SettingsStore settings) {
        StringBuilder out = new StringBuilder();
        if (chatEnabled(settings)) out.append("chat");
        if (planEnabled(settings)) {
            if (out.length() > 0) out.append(", ");
            out.append("plan");
        }
        if (controlEnabled(settings)) {
            if (out.length() > 0) out.append(", ");
            out.append("phone");
        }
        return out.length() == 0 ? "agent" : out.toString();
    }

    /**
     * The tool catalog of one turn: the full registry, or nothing for a model without tools.
     *
     * <p>It never depends on a switch or a permission mode, so the tool declarations of a
     * conversation are constant and stay inside the provider's cached prefix.</p>
     *
     * @param catalog application tool catalog
     * @param model selected model
     * @return the registry to declare for this turn
     */
    public static ToolRegistry catalog(cn.lineai.tool.api.ToolCatalog catalog, ModelConfig model) {
        return model.toolCallLimit == 0 ? new ToolRegistry() : catalog.registry();
    }

    /**
     * Applies one slash-command mode: toggles its switch, and clears every switch for agent.
     *
     * <p>The commands used to be exclusive choices; they are now shortcuts for the same switches
     * the sheet exposes, so typing {@code /plan} twice returns to the previous state.</p>
     *
     * @param settings settings store holding the switches
     * @param command one of the {@link ChatMode} identifiers
     */
    public static void applyModeCommand(SettingsStore settings, String command) {
        String mode = ChatMode.normalize(command);
        if (ChatMode.AGENT.equals(mode)) {
            settings.put(MODE_CHAT_KEY, "false");
            settings.put(MODE_PLAN_KEY, "false");
            settings.put(MODE_CONTROL_KEY, "false");
            return;
        }
        String key = ChatMode.CHAT.equals(mode) ? MODE_CHAT_KEY
                : ChatMode.PLAN.equals(mode) ? MODE_PLAN_KEY : MODE_CONTROL_KEY;
        setSwitch(settings, key, !"true".equals(settings.get(key, "false")));
    }

    /**
     * Admission decision for one call under the current switches and permission mode.
     *
     * @param settings settings store holding the switches
     * @param tool the declared tool being called
     * @return {@code null} when the call may run, otherwise the refusal text shown to the model
     */
    public static String denyReason(SettingsStore settings, Tool tool) {
        boolean phone = tool.kind() == ToolKind.PHONE;
        if (READONLY.equals(mode(settings)) && tool.mutating()) {
            return "Tool " + tool.name() + " is unavailable: the session permission is read-only.";
        }
        if (phone && !controlEnabled(settings)) {
            return "Tool " + tool.name() + " is unavailable: the phone-control switch is off.";
        }
        // The read-only switches lock the workspace, not the device: phone control stays usable
        // beside them and is governed by its own switch and the permission mode.
        if (!phone && tool.mutating() && workspaceLocked(settings)) {
            return "Tool " + tool.name() + " is unavailable: the "
                    + (planEnabled(settings) ? "plan" : "chat")
                    + " switch keeps the workspace read-only. Answer, or ask the user to turn the"
                    + " switch off before changing files.";
        }
        return null;
    }

    /** One-time migration of the legacy single-choice mode into the three switches. */
    private static void ensureMigrated(SettingsStore settings) {
        if ("1".equals(settings.get(MODE_MIGRATED_KEY, ""))) return;
        String legacy = ChatMode.normalize(settings.get(CHAT_MODE_KEY, ChatMode.AGENT));
        settings.put(MODE_CHAT_KEY, ChatMode.CHAT.equals(legacy) ? "true" : "false");
        settings.put(MODE_PLAN_KEY, ChatMode.PLAN.equals(legacy) ? "true" : "false");
        settings.put(MODE_CONTROL_KEY, ChatMode.CONTROL.equals(legacy) ? "true" : "false");
        settings.put(MODE_MIGRATED_KEY, "1");
    }
}
