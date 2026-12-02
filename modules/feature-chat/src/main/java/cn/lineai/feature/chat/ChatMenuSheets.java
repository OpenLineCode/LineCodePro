package cn.lineai.feature.chat;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.Toast;

import cn.lineai.core.model.ModelConfig;
import cn.lineai.ui.i18n.R;
import cn.lineai.ui.kit.Sheets;
import cn.lineai.ui.kit.Ui;
import cn.lineai.ui.tokens.Tokens;

/**
 * Chat menu sheets from C++ {@code chat_overlays.cpp}: the more menu (6 described rows), the
 * permission menu (3 modes + manage-all-files + revoke grants), the compaction confirmation and
 * the context menu. All use {@link Sheets#showBottom} framing.
 */
public final class ChatMenuSheets {

    /** Fixed sheet metrics in dp. */
    private static final int DESCRIBED_ROW_MIN_DP = 69;
    private static final int PLAIN_ROW_MIN_DP = 52;
    private static final int PERMISSION_STORAGE_ROW_MIN_DP = 86;
    private static final int CONTEXT_TITLE_HEIGHT_DP = 52;

    /** Static utility; not instantiable. */
    private ChatMenuSheets() {
    }

    // ------------------------------------------------------------------ more

    /** More-options sheet: tutorial, settings, export, compaction and clear conversation. */
    public static void showMore(ChatHost host) {
        Context context = host.activity();
        Tokens tokens = host.tokens();
        LinearLayout panel = ChatSheets.standardPanel(host,
                context.getString(R.string.common_more));
        addRow(host, panel, R.string.sheet_more_tutorial, R.string.sheet_more_tutorial_desc,
                host::openTutorial);
        addRow(host, panel, R.string.screen_settings_title, R.string.sheet_more_settings_desc,
                host::openSettings);
        addRow(host, panel, R.string.sheet_more_export, R.string.sheet_more_export_desc,
                host::requestChatExport);
        addRow(host, panel, R.string.sheet_more_compact, R.string.sheet_more_compact_desc,
                () -> showCompaction(host, () -> compactContext(host)));
        addRow(host, panel, R.string.sheet_more_clear, R.string.sheet_more_clear_desc, () -> {
            String id = host.chat().conversationId();
            if (!id.isEmpty()) {
                host.chat().deleteConversation(id);
            }
            host.chat().newConversation();
        });
        panel.addView(ChatSheets.bottomSpacer(host, 12));
        Sheets.showBottom(context, tokens, panel);
    }

    /** Adds one described row that dismisses the sheet before running its action. */
    private static void addRow(ChatHost host, LinearLayout panel, int title, int detail,
                               Runnable action) {
        Context context = host.activity();
        LinearLayout row = ChatSheets.describedRow(host, context.getString(title),
                context.getString(detail), false, DESCRIBED_ROW_MIN_DP);
        row.setOnClickListener(v -> {
            ChatSheets.dismiss(row);
            action.run();
        });
        panel.addView(row, new LinearLayout.LayoutParams(-1, -2));
    }

    // ------------------------------------------------------------ permissions

    /** Permission sheet: auto/confirm/readonly with checkmarks, storage grant and revoke note. */
    public static void showPermission(ChatHost host) {
        Context context = host.activity();
        Tokens tokens = host.tokens();
        LinearLayout panel = ChatSheets.standardPanel(host,
                context.getString(R.string.sheet_title_permissions));
        String current = ChatSheets.permissionMode(host);
        String[] modes = {ToolModes.AUTO, ToolModes.CONFIRM, ToolModes.READONLY};
        int[] labels = {R.string.permission_mode_auto, R.string.permission_mode_confirm,
                R.string.permission_mode_readonly};
        int[] descriptions = {R.string.permission_mode_auto_desc,
                R.string.permission_mode_confirm_desc,
                R.string.permission_mode_readonly_desc};
        for (int i = 0; i < modes.length; i++) {
            String mode = modes[i];
            LinearLayout row = ChatSheets.describedRow(host, context.getString(labels[i]),
                    context.getString(descriptions[i]), mode.equals(current),
                    DESCRIBED_ROW_MIN_DP);
            row.setOnClickListener(v -> {
                ToolModes.setMode(host.settings(), mode);
                ChatSheets.dismiss(row);
            });
            panel.addView(row, new LinearLayout.LayoutParams(-1, -2));
        }
        boolean granted = storageGranted();
        LinearLayout storage = ChatSheets.describedRow(host,
                context.getString(R.string.permission_mode_manage_all_files),
                context.getString(granted ? R.string.permission_mode_storage_granted
                        : R.string.permission_mode_storage_required),
                granted, PERMISSION_STORAGE_ROW_MIN_DP);
        storage.setOnClickListener(v -> openStorageSettings(host));
        panel.addView(storage, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout revoke = ChatSheets.describedRow(host,
                context.getString(R.string.chat_permissions_clear), null, false,
                PLAIN_ROW_MIN_DP);
        revoke.setOnClickListener(v -> {
            ChatSheets.dismiss(revoke);
            Toast.makeText(context, R.string.chat_permissions_cleared, Toast.LENGTH_SHORT).show();
        });
        panel.addView(revoke, new LinearLayout.LayoutParams(-1, -2));
        panel.addView(ChatSheets.bottomSpacer(host, 12));
        Sheets.showBottom(context, tokens, panel);
    }

    /** True when all-files access is already granted (or not required below API 30). */
    private static boolean storageGranted() {
        return Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager();
    }

    /** Deep-links to the system all-files-access page for this app. */
    private static void openStorageSettings(ChatHost host) {
        if (Build.VERSION.SDK_INT < 30) {
            host.unavailable();
            return;
        }
        Intent intent = new Intent(
                android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:" + host.activity().getPackageName()));
        try {
            host.activity().startActivity(intent);
        } catch (ActivityNotFoundException error) {
            host.unavailable();
        }
    }

    // ------------------------------------------------------------- compaction

    /** Runs manual compaction and toasts the mapped outcome. */
    private static void compactContext(ChatHost host) {
        host.chat().compactContext(result -> {
            int text;
            switch (result) {
                case DONE:
                    text = R.string.context_compact_success;
                    break;
                case NO_MODEL:
                    text = R.string.context_compact_no_model;
                    break;
                case INSUFFICIENT:
                    text = R.string.context_compact_insufficient;
                    break;
                case BUSY:
                    text = R.string.context_compact_busy;
                    break;
                default:
                    text = R.string.context_compact_failed;
                    break;
            }
            Toast.makeText(host.activity(), text, Toast.LENGTH_SHORT).show();
        });
    }

    /** Compaction confirmation sheet; the confirm row runs the supplied callback. */
    public static void showCompaction(ChatHost host, Runnable onConfirm) {
        Context context = host.activity();
        Tokens tokens = host.tokens();
        LinearLayout panel = ChatSheets.standardPanel(host,
                context.getString(R.string.sheet_more_compact));
        LinearLayout confirm = ChatSheets.describedRow(host,
                context.getString(R.string.context_compact_confirm),
                context.getString(R.string.context_compact_confirm_desc), false,
                DESCRIBED_ROW_MIN_DP);
        confirm.setOnClickListener(v -> {
            ChatSheets.dismiss(confirm);
            if (onConfirm != null) {
                onConfirm.run();
            }
        });
        panel.addView(confirm, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout cancel = ChatSheets.describedRow(host,
                context.getString(R.string.common_cancel),
                context.getString(R.string.context_compact_cancel_desc), false,
                DESCRIBED_ROW_MIN_DP);
        cancel.setOnClickListener(v -> ChatSheets.dismiss(cancel));
        panel.addView(cancel, new LinearLayout.LayoutParams(-1, -2));
        panel.addView(ChatSheets.bottomSpacer(host, 12));
        Sheets.showBottom(context, tokens, panel);
    }

    // ----------------------------------------------------------- context menu

    /** Context menu: attachments, image, model, chat mode, workspace, permissions, settings. */
    public static void showContextMenu(ChatHost host) {
        Context context = host.activity();
        Tokens tokens = host.tokens();
        LinearLayout panel = ChatSheets.column(context);
        Ui.padding(panel, 28, 24, 28, 28);
        android.widget.TextView title = Ui.medium(context,
                context.getString(R.string.chat_context_title), 22, tokens.text);
        panel.addView(title, new LinearLayout.LayoutParams(-1, ChatSheets.dp(context,
                CONTEXT_TITLE_HEIGHT_DP)));
        ModelConfig model = host.models().selected();
        String modelLabel = model == null ? context.getString(R.string.slash_command_model_title)
                : model.displayName();
        addPlainRow(host, panel, context.getString(R.string.chat_context_files),
                () -> host.showChatAttachmentPicker());
        addPlainRow(host, panel, context.getString(R.string.chat_context_image),
                host::pickChatImage);
        addPlainRow(host, panel, modelLabel, () -> ChatSheets.showModelPicker(host));
        addPlainRow(host, panel, context.getString(R.string.chat_context_mode,
                        ToolModes.summary(host.settings())),
                () -> ChatMenuSheets.showChatMode(host));
        addPlainRow(host, panel, context.getString(R.string.chat_context_workspace),
                host::openWorkspaceProjects);
        addPlainRow(host, panel, context.getString(R.string.header_permission_desc),
                () -> ChatSheets.showPermission(host));
        addPlainRow(host, panel, context.getString(R.string.chat_context_settings),
                host::openSettings);
        addPlainRow(host, panel, context.getString(R.string.common_more),
                () -> ChatSheets.showMore(host));
        Sheets.showBottom(context, tokens, panel);
    }

    /** Adds one plain row that dismisses the sheet before running its action. */
    private static void addPlainRow(ChatHost host, LinearLayout panel, String label,
                                    Runnable action) {
        LinearLayout row = ChatSheets.plainRow(host, label);
        row.setOnClickListener(v -> {
            ChatSheets.dismiss(row);
            action.run();
        });
        panel.addView(row, new LinearLayout.LayoutParams(-1, -2));
    }

    // -------------------------------------------------------------- chat mode

    /**
     * Session switch sheet: chat, plan and phone control are independent toggles.
     *
     * <p>The switches combine. Both read-only switches refuse workspace mutation at execution
     * time; read-only permission additionally rules out phone control, so that row is disabled
     * with an explanatory line instead of silently flipping another setting.</p>
     */
    public static void showChatMode(ChatHost host) {
        Context context = host.activity();
        Tokens tokens = host.tokens();
        LinearLayout panel = ChatSheets.pickerPanel(host, R.string.chat_mode_title,
                context.getString(R.string.chat_mode_hint));
        boolean readOnly = ToolModes.READONLY.equals(ToolModes.mode(host.settings()));
        addSwitchRow(host, panel, R.string.chat_mode_chat, R.string.chat_mode_chat_desc,
                ToolModes.chatEnabled(host.settings()), true,
                ToolModes.MODE_CHAT_KEY);
        addSwitchRow(host, panel, R.string.chat_mode_plan, R.string.chat_mode_plan_desc,
                ToolModes.planEnabled(host.settings()), true,
                ToolModes.MODE_PLAN_KEY);
        addSwitchRow(host, panel, R.string.chat_mode_control,
                readOnly ? R.string.chat_mode_control_locked : R.string.chat_mode_control_desc,
                ToolModes.controlEnabled(host.settings()), !readOnly,
                ToolModes.MODE_CONTROL_KEY);
        panel.addView(ChatSheets.bottomSpacer(host, 12));
        Sheets.showBottom(context, tokens, panel, ChatSheets.PICKER_MAX_HEIGHT_DP);
    }

    /**
     * Adds one labelled switch row.
     *
     * <p>The switch owns the interaction: tapping the row flips it through the same listener, so a
     * change is persisted exactly once.</p>
     */
    private static void addSwitchRow(ChatHost host, LinearLayout panel, int titleRes, int detailRes,
                                     boolean checked, boolean enabled, String key) {
        Context context = host.activity();
        Tokens tokens = host.tokens();
        LinearLayout row = ChatSheets.row(context);
        row.setMinimumHeight(ChatSheets.dp(context, DESCRIBED_ROW_MIN_DP));
        Ui.padding(row, 16, 14, 16, 14);
        LinearLayout labels = ChatSheets.column(context);
        labels.addView(ChatSheets.text(context, context.getString(titleRes), Tokens.FONT_MD,
                tokens.text), new LinearLayout.LayoutParams(-1, -2));
        android.widget.TextView detail = ChatSheets.text(context,
                context.getString(detailRes), Tokens.FONT_XS, tokens.textTertiary);
        LinearLayout.LayoutParams detailParams = new LinearLayout.LayoutParams(-1, -2);
        detailParams.topMargin = ChatSheets.dp(context, 2);
        labels.addView(detail, detailParams);
        row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1f));
        android.widget.Switch toggle = new android.widget.Switch(context);
        toggle.setChecked(checked);
        toggle.setEnabled(enabled);
        toggle.setContentDescription(context.getString(titleRes));
        toggle.setOnCheckedChangeListener((button, value) -> {
            ToolModes.setSwitch(host.settings(), key, value);
            host.chat().refreshModel();
        });
        row.addView(toggle, new LinearLayout.LayoutParams(-2, -2));
        if (enabled) {
            row.setOnClickListener(v -> toggle.setChecked(!toggle.isChecked()));
        } else {
            row.setAlpha(0.5f);
        }
        panel.addView(row, new LinearLayout.LayoutParams(-1, -2));
    }

}
