package app.buddy.assistant;

import android.content.Context;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Settings → Tools and connections → Tools: each phone tool on or off, the user's choice (ToolsActivity). A tool that is off
 * is in no agent's tool list, and a call to it anyway (an agent that listed its tools earlier) is refused.
 */
final class ToolSwitch {
    /** Always on: the approval cards. Without them an agent couldn't ask the user before a risky step. */
    static final Set<String> LOCKED = new HashSet<>(Arrays.asList("confirm", "ask"));

    private static final Set<String> PROGRAMMING = new HashSet<>(Arrays.asList(
            "save_to_downloads", "team", "team_change", "team_start", "phone_shell", "run_on_computer"));

    private static final Set<String> REQUIRES_A11Y = new HashSet<>(Arrays.asList(
            "read_screen", "screenshot", "tap", "long_press", "type_text", "scroll", "swipe", "press",
            "find", "collect", "do_steps", "routine", "wait_for", "point_out"));

    private static final Set<String> PRIVATE_DATA = new HashSet<>(Arrays.asList(
            "call_log", "sms_list", "clipboard_read", "location", "calendar_events", "notifications"));

    /** Off until the user turns them on. */
    private static final Set<String> DEFAULT_OFF = new HashSet<>(Arrays.asList("call_log", "sms_list"));

    /** Read through background mode's helper: not offered while background mode isn't set up (the switch stays). */
    private static final Set<String> NEEDS_HELPER = new HashSet<>(Arrays.asList("call_log", "sms_list"));

    /** {group, its tools}, as the screen shows them; every tool Buddy has is in one. */
    static final String[][] GROUPS = {
            {"screen", "read_screen", "screenshot", "tap", "long_press", "type_text", "scroll", "swipe", "press",
                    "find", "collect", "do_steps", "routine", "wait", "wait_for", "point_out"},
            {"apps", "open_app", "list_apps", "open_url", "share", "save_to_downloads", "install_apk",
                    "wait_for_install", "update_buddy"},
            {"info", "device_status", "notifications", "reply_notification", "location", "calendar_events",
                    "add_calendar_event", "media", "clipboard_read", "clipboard_write", "call_log", "sms_list"},
            {"quick", "set_alarm", "set_timer", "take_photo", "notify"},
            {"talk", "confirm", "ask"},
            {"browser", "browser_open", "browser_read", "browser_click", "browser_type", "browser_scroll",
                    "browser_back", "browser_screenshot", "browser_tabs"},
            {"schedule", "schedule_message", "list_scheduled", "cancel_scheduled", "add_notification_rule"},
            {"advanced", "team", "team_change", "team_start", "phone_shell", "run_on_computer"},
    };

    private ToolSwitch() {
    }

    /** In Settings: what every chat follows unless it has its own choice. */
    static boolean on(Context c, String tool) {
        return LOCKED.contains(tool) || Prefs.toolOn(c, tool, !DEFAULT_OFF.contains(tool));
    }

    /** In this chat: its own choice (Chat options → Tools), else Settings; null (no chat) is Settings. */
    static boolean on(Context c, String tool, Sessions.Session chat) {
        if (LOCKED.contains(tool)) return true;
        chat = owner(c, chat);
        Boolean own = chat == null ? null : chat.tools.get(tool);
        return own != null ? own : on(c, tool);
    }

    private static Sessions.Session owner(Context c, Sessions.Session chat) {
        // A member follows its parent chat's current choices.
        if (chat != null && !chat.parent.isEmpty()) {
            Sessions.Session p = ChatHub.get(c).sessions.find(chat.parent);
            if (p != null) chat = p;
        }
        return chat;
    }

    static boolean onDemand(Context c, Sessions.Session chat) {
        chat = owner(c, chat);
        Boolean own = chat == null ? null : chat.toolsOnDemand;
        return own != null ? own : Prefs.toolsOnDemand(c);
    }

    /** On, and usable on this phone now: what an agent is offered. */
    static boolean offered(Context c, String tool, Sessions.Session chat) {
        return on(c, tool, chat)
                && (!NEEDS_HELPER.contains(tool) || Background.setUp(c));
    }

    static boolean requiresAccessibility(String tool) {
        return REQUIRES_A11Y.contains(tool);
    }

    static boolean groupNeedsAccessibility(String[] group) {
        for (int i = 1; i < group.length; i++) if (requiresAccessibility(group[i])) return true;
        return false;
    }

    static boolean accessibilityReady() {
        BuddyRuntime runtime = BuddyRuntime.get();
        return runtime != null && runtime.hasAccessibility();
    }

    static boolean usableWithAccessibility(String tool, boolean connected) {
        return connected || !requiresAccessibility(tool);
    }

    static String accessibilityUnavailable(String tool) {
        return "Accessibility is off or not connected. To use " + tool
                + ", turn on Buddy in Android Settings → Accessibility, then try again.";
    }

    /** For the agent calling now: its chat's choice, or Settings for a session outside Buddy. */
    static boolean onForCaller(Context c, String tool) {
        return on(c, tool, caller(c));
    }

    static Sessions.Session caller(Context c) {
        String id = McpServer.CALLER_CHAT.get();
        return id == null ? null : ChatHub.get(c).sessions.find(id);
    }

    enum Preset { PROGRAMMING, BASIC, PHONE, ALL }

    static void apply(Context c, Sessions.Session chat, Preset preset) {
        Map<String, Boolean> changes = new LinkedHashMap<>();
        Set<String> enabled = presetTools(preset);
        for (String[] group : GROUPS) {
            for (int i = 1; i < group.length; i++) {
                changes.put(group[i], enabled.contains(group[i]));
            }
        }
        save(c, chat, changes, true);
    }

    static Set<String> presetTools(Preset preset) {
        Set<String> enabled = new HashSet<>(LOCKED);
        for (String[] group : GROUPS) {
            boolean phone = !"browser".equals(group[0]) && !"advanced".equals(group[0]);
            for (int i = 1; i < group.length; i++) {
                String tool = group[i];
                if (preset == Preset.ALL
                        || (preset == Preset.PHONE && phone && !DEFAULT_OFF.contains(tool))
                        || (preset == Preset.BASIC && !requiresAccessibility(tool) && !PRIVATE_DATA.contains(tool))
                        || (preset == Preset.PROGRAMMING && PROGRAMMING.contains(tool))) enabled.add(tool);
            }
        }
        return enabled;
    }

    static boolean presetNeedsAccessibility(Preset preset) {
        return !Collections.disjoint(presetTools(preset), REQUIRES_A11Y);
    }

    static void setGroup(Context c, Sessions.Session chat, String[] group, boolean on) {
        Map<String, Boolean> changes = new LinkedHashMap<>();
        for (int i = 1; i < group.length; i++) changes.put(group[i], on);
        save(c, chat, changes, true);
    }

    static void set(Context c, Sessions.Session chat, String tool, boolean on) {
        save(c, chat, Collections.singletonMap(tool, on), false);
    }

    private static void save(Context c, Sessions.Session chat, Map<String, Boolean> changes, boolean keepOverrides) {
        Map<String, Boolean> updates = new LinkedHashMap<>();
        for (Map.Entry<String, Boolean> change : changes.entrySet()) {
            String tool = change.getKey();
            boolean on = change.getValue();
            if (!LOCKED.contains(tool)) {
                updates.put(tool, chat != null && !keepOverrides && on == on(c, tool) ? null : on);
            }
        }
        if (chat == null) Prefs.setTools(c, updates);
        else ChatHub.get(c).setTools(chat, updates);
    }

    /** What an agent is told when it calls a tool that is off. */
    static String refusal(String tool) {
        return "The user turned the " + tool + " tool off (Buddy's Settings → Tools and connections → Tools, or this chat's "
                + "Chat options → Tools). Do the task without it if you can; otherwise tell them it needs that tool.";
    }
}
