package app.buddy.assistant;

import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import static app.buddy.assistant.Ui.*;

/**
 * Settings → Tools and connections → Tools: every phone tool, grouped, each with a switch (see ToolSwitch). With a chat (Chat
 * options → Tools) the same list for that chat alone: a switch there is the chat's own choice, the others follow
 * Settings.
 */
public class ToolsActivity extends Screen {
    static final String EXTRA_CHAT = "chat";
    private LinearLayout body;
    /** The chat whose tools these are, or null for Settings. */
    private Sessions.Session chat;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = column(this);
        root.setBackgroundColor(BG);
        LinearLayout top = row(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPaddingRelative(dp(this, 4), dp(this, 4), dp(this, 16), dp(this, 4));
        ImageButton back = iconButton(this, R.drawable.ms_arrow_back, getString(R.string.perms_back));
        back.setLayoutParams(new LinearLayout.LayoutParams(dp(this, 44), dp(this, 44)));
        back.setOnClickListener(v -> finish());
        top.addView(back);
        String id = getIntent().getStringExtra(EXTRA_CHAT);
        if (id != null) {
            chat = ChatHub.get(this).sessions.find(id);
            if (chat == null) { // deleted meanwhile
                finish();
                return;
            }
        }
        TextView t = title(this, getString(chat == null ? R.string.tools_title : R.string.tools_chat_title), 18);
        t.setPaddingRelative(dp(this, 6), 0, 0, 0);
        top.addView(t, weight1());
        root.addView(top, full());
        ScrollView sv = new ScrollView(this);
        body = column(this);
        body.setPaddingRelative(dp(this, 20), dp(this, 4), dp(this, 20), dp(this, 32));
        sv.addView(body);
        root.addView(sv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(BG);
        frame.setFitsSystemWindows(true);
        frame.addView(root);
        setContentView(protect(frame)); // the user's own: an agent must never turn a tool back on
        build();
    }

    private void build() {
        body.removeAllViews();
        body.addView(text(this, getString(chat == null ? R.string.tools_intro : R.string.tools_chat_intro), 13, MUTED),
                full());
        body.addView(switchRow(this, getString(R.string.tools_on_demand), getString(R.string.tools_on_demand_info),
                ToolSwitch.onDemand(this, chat), on -> {
                    if (chat == null) Prefs.setToolsOnDemand(this, on);
                    else ChatHub.get(this).setToolsOnDemand(chat, on);
                    build();
                }), full());
        body.addView(sectionLabel(this, getString(R.string.tools_presets)), full());
        addPreset(R.string.tools_preset_programming, ToolSwitch.Preset.PROGRAMMING);
        addPreset(R.string.tools_preset_basic, ToolSwitch.Preset.BASIC);
        addPreset(R.string.tools_preset_phone, ToolSwitch.Preset.PHONE);
        addPreset(R.string.tools_preset_all, ToolSwitch.Preset.ALL);
        if (chat != null && (!chat.tools.isEmpty() || chat.toolsOnDemand != null)) {
            android.widget.Button same = outlinedButton(this, getString(R.string.tools_chat_reset), TEXT);
            same.setOnClickListener(v -> {
                ChatHub.get(this).clearTools(chat);
                build();
            });
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                    dp(this, 40));
            sp.topMargin = dp(this, 12);
            body.addView(same, sp);
        }
        for (String[] g : ToolSwitch.GROUPS) {
            String label = str("tools_group_" + g[0], g[0]);
            boolean adjustable = false, allOn = true;
            for (int i = 1; i < g.length; i++) {
                if (ToolSwitch.LOCKED.contains(g[i])) continue;
                adjustable = true;
                allOn &= ToolSwitch.on(this, g[i], chat);
            }
            boolean needsAccess = ToolSwitch.groupNeedsAccessibility(g);
            LinearLayout heading = switchRow(this, accessibilityLabel(label, needsAccess),
                    getString(adjustable ? R.string.tools_group_switch : R.string.tools_always_on),
                    allOn, on -> {
                if (canChange(on && needsAccess)) ToolSwitch.setGroup(this, chat, g, on);
                build();
            });
            if (!adjustable) {
                heading.getChildAt(1).setAlpha(0.5f);
                heading.setOnClickListener(null);
                heading.setClickable(false);
            }
            body.addView(heading, full());
            if ("browser".equals(g[0]) && !Browser.available(this)) {
                TextView note = text(this, getString(R.string.tools_browser_off), 12, MUTED);
                note.setPaddingRelative(dp(this, 4), 0, dp(this, 4), dp(this, 8));
                body.addView(note, full());
            }
            LinearLayout box = group(this);
            for (int i = 1; i < g.length; i++) addToGroup(this, box, toolRow(g[i]), 16);
            if ("info".equals(g[0]) && chat == null) { // codes in SMS: hidden unless the user wants them (issue #39)
                addToGroup(this, box, switchRow(this, getString(R.string.tools_sms_codes),
                        getString(R.string.tools_sms_codes_info), Prefs.smsCodes(this), on -> Prefs.setSmsCodes(this, on)), 16);
            }
            body.addView(box, full());
        }
    }

    private void addPreset(int label, ToolSwitch.Preset preset) {
        boolean needsAccess = ToolSwitch.presetNeedsAccessibility(preset);
        android.widget.Button button = outlinedButton(this, accessibilityLabel(getString(label), needsAccess), TEXT);
        button.setOnClickListener(v -> {
            if (canChange(needsAccess)) ToolSwitch.apply(this, chat, preset);
            build();
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(this, 44));
        lp.topMargin = dp(this, 4);
        body.addView(button, lp);
    }

    private View toolRow(String tool) {
        boolean locked = ToolSwitch.LOCKED.contains(tool);
        LinearLayout r = switchRow(this, str("tool_" + tool, tool), str("tool_" + tool + "_info", ""),
                ToolSwitch.on(this, tool, chat), on -> {
                    if (canChange(on && ToolSwitch.requiresAccessibility(tool))) ToolSwitch.set(this, chat, tool, on);
                    build();
                });
        // the name agents call it by, for whoever reads their steps; and in a chat, whether the choice is its own
        boolean own = chat != null && chat.tools.containsKey(tool);
        String label = accessibilityLabel(tool, ToolSwitch.requiresAccessibility(tool));
        TextView name = monoText(this, own ? label + " · " + getString(R.string.tools_chat_own) : label, 11,
                own ? ACCENT_TEXT : MUTED);
        name.setPaddingRelative(0, dp(this, 4), 0, 0);
        ((LinearLayout) r.getChildAt(0)).addView(name);
        if (locked) { // the approval cards: always there
            r.getChildAt(1).setAlpha(0.5f);
            r.setOnClickListener(v -> Toast.makeText(this, R.string.tools_always_on, Toast.LENGTH_SHORT).show());
        }
        return r;
    }

    private String accessibilityLabel(String label, boolean required) {
        return required ? label + " · " + getString(R.string.tools_accessibility_needed) : label;
    }

    private boolean canChange(boolean requiresAccessibility) {
        if (!requiresAccessibility || SetupState.accessibilityEnabled(this)) return true;
        explainAccessibility(this);
        return false;
    }

    /** tools_group_screen, tool_tap, tool_tap_info: named after the tool (no build step shrinks resources away). */
    private String str(String name, String fallback) {
        int id = getResources().getIdentifier(name, "string", getPackageName());
        return id == 0 ? fallback : getString(id);
    }
}
