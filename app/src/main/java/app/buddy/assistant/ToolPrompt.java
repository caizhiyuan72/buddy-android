package app.buddy.assistant;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;

import java.io.InputStream;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;

/** Builds both model-facing prompts from the same enabled inventory as tools/list. */
final class ToolPrompt {
    private static final String SECTION = "<!-- tools:";
    private static Map<String, String> sections;

    final JSONArray schema;
    final boolean onDemand, lite;
    private final Set<String> enabled, direct;
    private final boolean screen, browser;

    ToolPrompt(JSONArray enabled, boolean onDemand, Sessions.Session chat) throws JSONException {
        this.enabled = ToolDiscovery.names(enabled);
        this.onDemand = onDemand;
        lite = Lite.on(chat);
        if (onDemand) schema = ToolDiscovery.schema(enabled, chat != null && chat.team != null);
        else schema = lite ? Lite.filter(enabled, chat) : enabled;
        direct = ToolDiscovery.names(schema);
        screen = this.enabled.stream().anyMatch(ToolSwitch::requiresAccessibility);
        browser = this.enabled.stream().anyMatch(name -> name.startsWith("browser_"));
    }

    String mcp() {
        StringJoiner prompt = new StringJoiner("\n");
        prompt.add(McpServer.INSTRUCTIONS);
        if (screen && enabled.contains("read_screen")) {
            prompt.add("For screen actions, call read_screen before and after each action. Element ids change on each read.");
        }
        if (browser) prompt.add("The browser_* tools operate a separate browser for public web pages.");
        if (enabled.contains("schedule_message")) prompt.add("Use schedule_message for work at a later time.");
        if (enabled.contains("add_notification_rule")) prompt.add("Use add_notification_rule for recurring notification triggers.");
        if (enabled.contains("update_buddy")) prompt.add("Use update_buddy to check for updates and ask before installing.");
        if (enabled.contains("delegate") && enabled.contains("subagents")) {
            prompt.add("Use delegate to start sub-agents and subagents to read their reports.");
        }
        if (onDemand) prompt.add(ToolDiscovery.instructions(enabled));
        return prompt.toString();
    }

    String agent(Context c) {
        return agent(sections(c));
    }

    String agent(Map<String, String> text) {
        StringJoiner prompt = new StringJoiner("\n\n");
        add(prompt, text, "core");
        boolean shortScreen = onDemand || lite;
        if (screen) add(prompt, text, shortScreen ? "screen-short" : "screen");
        if (enabled.contains("read_screen")) add(prompt, text, shortScreen ? "read_screen-short" : "read_screen");
        if (lite && !onDemand && enabled.contains("tap")) add(prompt, text, "lite-keypad");
        if (lite && !onDemand && enabled.contains("read_screen")) add(prompt, text, "lite-finish");
        if (!shortScreen) {
            for (String name : new String[]{"screenshot", "type_text", "open_app", "point_out"}) {
                if (enabled.contains(name)) add(prompt, text, name);
            }
            if (enabled.contains("read_screen") || enabled.contains("browser_read")) add(prompt, text, "tips");
        }
        for (String name : new String[]{"notify", "schedule_message", "add_notification_rule", "update_buddy",
                "wait_for_install"}) {
            if (enabled.contains(name)) add(prompt, text, name);
        }
        if (enabled.contains("delegate") && enabled.contains("subagents")) add(prompt, text, "legacy_team");
        if (browser) add(prompt, text, "browser");
        if (onDemand) prompt.add(ToolDiscovery.instructions(enabled));
        else if (direct.contains(Lite.MORE)) {
            prompt.add("Call more_tools with a group when the task needs tools beyond those already listed.");
        }
        return prompt.toString();
    }

    private static void add(StringJoiner prompt, Map<String, String> text, String key) {
        String section = text.get(key);
        if (section != null && !section.isEmpty()) prompt.add(section);
    }

    private static synchronized Map<String, String> sections(Context c) {
        if (sections != null) return sections;
        Map<String, String> text;
        try (InputStream in = c.getAssets().open("linux/system-prompt.md")) {
            text = parse(Connections.read(in));
        } catch (Exception e) {
            return Collections.singletonMap("core", McpServer.INSTRUCTIONS);
        }
        try (InputStream in = c.getAssets().open("linux/browser-prompt.md")) {
            text.put("browser", Connections.read(in).trim());
        } catch (Exception ignored) {
        }
        sections = text;
        return sections;
    }

    static Map<String, String> parse(String template) {
        Map<String, String> text = new LinkedHashMap<>();
        String current = "core";
        StringBuilder content = new StringBuilder();
        for (String line : template.split("\n")) {
            if (line.startsWith(SECTION) && line.endsWith(" -->")) {
                text.put(current, content.toString().trim());
                current = line.substring(SECTION.length(), line.length() - " -->".length());
                content.setLength(0);
            } else {
                content.append(line).append('\n');
            }
        }
        text.put(current, content.toString().trim());
        return text;
    }
}
