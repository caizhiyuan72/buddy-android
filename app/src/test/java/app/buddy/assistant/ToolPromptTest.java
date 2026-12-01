package app.buddy.assistant;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;

import static org.junit.Assert.*;

public class ToolPromptTest {
    @Test
    public void presetsMatchTheirAccessibilityAndPrivacyRequirements() {
        HashSet<String> screen = new HashSet<>(Arrays.asList("read_screen", "screenshot", "tap", "long_press",
                "type_text", "scroll", "swipe", "press", "find", "collect", "do_steps", "routine", "wait_for", "point_out"));
        HashSet<String> grouped = new HashSet<>();
        for (String[] group : ToolSwitch.GROUPS) {
            boolean needsAccess = false;
            for (int i = 1; i < group.length; i++) {
                grouped.add(group[i]);
                assertEquals(group[i], screen.contains(group[i]), ToolSwitch.requiresAccessibility(group[i]));
                needsAccess |= screen.contains(group[i]);
            }
            assertEquals(needsAccess, ToolSwitch.groupNeedsAccessibility(group));
        }
        assertEquals(new HashSet<>(Arrays.asList("confirm", "ask", "save_to_downloads", "team", "team_change",
                "team_start", "phone_shell", "run_on_computer")), ToolSwitch.presetTools(ToolSwitch.Preset.PROGRAMMING));
        java.util.Set<String> basic = ToolSwitch.presetTools(ToolSwitch.Preset.BASIC);
        assertTrue(basic.containsAll(Arrays.asList("open_app", "open_url", "install_apk", "wait_for_install",
                "update_buddy", "browser_open", "notify", "schedule_message", "phone_shell")));
        assertTrue(java.util.Collections.disjoint(basic, Arrays.asList("call_log", "sms_list", "clipboard_read", "location")));
        for (ToolSwitch.Preset preset : Arrays.asList(ToolSwitch.Preset.PROGRAMMING, ToolSwitch.Preset.BASIC)) {
            assertFalse(ToolSwitch.presetNeedsAccessibility(preset));
            assertTrue(java.util.Collections.disjoint(ToolSwitch.presetTools(preset), screen));
        }
        java.util.Set<String> phone = ToolSwitch.presetTools(ToolSwitch.Preset.PHONE);
        assertTrue(phone.containsAll(screen));
        assertFalse(phone.contains("sms_list"));
        assertFalse(phone.contains("call_log"));
        assertTrue(ToolSwitch.presetNeedsAccessibility(ToolSwitch.Preset.PHONE));
        assertTrue(ToolSwitch.presetNeedsAccessibility(ToolSwitch.Preset.ALL));
        assertEquals(grouped, ToolSwitch.presetTools(ToolSwitch.Preset.ALL));
    }

    @Test
    public void disconnectedAccessibilityFiltersTheSchemaAndPrompt() throws Exception {
        JSONArray configured = tools("confirm", "ask", "open_app", "browser_open", "read_screen", "tap", "point_out");
        JSONObject askProps = configured.getJSONObject(1).getJSONObject("inputSchema").getJSONObject("properties");
        askProps.put("highlight", new JSONObject()).put("browser_highlight", new JSONObject());
        JSONArray available = ToolDiscovery.available(configured, false);
        assertEquals(new HashSet<>(Arrays.asList("confirm", "ask", "open_app", "browser_open")),
                ToolDiscovery.names(available));
        JSONObject filteredAsk = available.getJSONObject(1).getJSONObject("inputSchema").getJSONObject("properties");
        assertFalse(filteredAsk.has("highlight"));
        assertTrue(filteredAsk.has("browser_highlight"));
        assertTrue(askProps.has("highlight"));
        for (boolean onDemand : new boolean[]{false, true}) {
            ToolPrompt prompt = new ToolPrompt(available, onDemand, null);
            for (String text : Arrays.asList(prompt.mcp(), prompt.agent(template()))) {
                assertFalse(text.contains("read_screen"));
                assertFalse(text.contains("Phone screen controls"));
                assertFalse(text.contains("Use the enabled phone screen tools"));
            }
            assertTrue(prompt.agent(template()).contains("browser_*"));
        }
        assertSame(configured, ToolDiscovery.available(configured, true));
    }

    @Test
    public void screenCallsGetAnAccessibilityMessageWhileCoreCallsCanProceed() throws Exception {
        JSONObject args = new JSONObject();
        for (String name : Arrays.asList("read_screen", "tap", "point_out")) {
            assertTrue(Tools.accessibilityFailure(name, args, false).contains("Android Settings → Accessibility"));
            assertNull(Tools.accessibilityFailure(name, args, true));
        }
        for (String name : ToolSwitch.presetTools(ToolSwitch.Preset.BASIC)) {
            assertNull(name, Tools.accessibilityFailure(name, args, false));
        }
        args.put("highlight", new JSONArray().put(3));
        assertTrue(Tools.accessibilityFailure("ask", args, false).contains("screen highlights"));
        args.put("browser_highlight", new JSONArray().put(new JSONObject().put("ref", 3)));
        assertNull(Tools.accessibilityFailure("ask", args, false));
    }

    @Test
    public void onDemandExposesCoreAndFiltersDiscovery() throws Exception {
        JSONArray enabled = tools("confirm", "ask", "team", "team_start", "phone_shell");
        assertEquals(new HashSet<>(Arrays.asList("confirm", "ask", "describe_tools", "call_tool")),
                ToolDiscovery.names(ToolDiscovery.schema(enabled, false)));
        assertTrue(ToolDiscovery.names(ToolDiscovery.schema(enabled, true)).contains("team"));
        assertEquals("talk: confirm, ask\nadvanced: team, team_start, phone_shell",
                ToolDiscovery.describe(enabled, new JSONObject()));

        JSONObject request = new JSONObject().put("group", "advanced")
                .put("names", new JSONArray(Arrays.asList("tap", "confirm", "phone_shell")));
        JSONArray matched = new JSONArray(ToolDiscovery.describe(enabled, request));
        assertEquals(1, matched.length());
        assertEquals("phone_shell", matched.getJSONObject(0).getString("name"));
        assertEquals("object", matched.getJSONObject(0).getJSONObject("inputSchema").getString("type"));
        assertFalse(ToolDiscovery.names(enabled).contains(ToolDiscovery.CALL));
    }

    @Test
    public void describeTreatsNullAndBlankFiltersAsAbsent() throws Exception {
        JSONArray enabled = tools("read_screen", "tap", "confirm");
        for (Object group : Arrays.asList(JSONObject.NULL, "", "  ")) {
            JSONObject request = new JSONObject().put("group", group)
                    .put("names", new JSONArray().put("read_screen"));
            JSONArray matched = new JSONArray(ToolDiscovery.describe(enabled, request));
            assertEquals(1, matched.length());
            assertEquals("read_screen", matched.getJSONObject(0).getString("name"));
        }
        for (Object names : Arrays.asList(JSONObject.NULL, new JSONArray())) {
            JSONObject request = new JSONObject().put("names", names);
            assertEquals("screen: read_screen, tap\ntalk: confirm", ToolDiscovery.describe(enabled, request));
            request.put("group", " screen ");
            assertEquals(2, new JSONArray(ToolDiscovery.describe(enabled, request)).length());
        }
    }

    @Test
    public void callToolDefaultsMissingAndNullArgumentsToAnEmptyObject() throws Exception {
        JSONObject input = new JSONObject().put("name", " read_screen ");
        ToolDiscovery.Invocation invocation = new ToolDiscovery.Invocation(input);
        assertEquals("read_screen", invocation.name);
        assertEquals(0, invocation.arguments.length());
        assertEquals(0, new ToolDiscovery.Invocation(input.put("arguments", JSONObject.NULL)).arguments.length());
        JSONObject arguments = new JSONObject().put("screen", "own");
        assertSame(arguments, new ToolDiscovery.Invocation(input.put("arguments", arguments)).arguments);
    }

    @Test
    public void callToolRejectsInvalidNamesAndNonObjectArguments() throws Exception {
        assertTrue(assertThrows(IllegalArgumentException.class,
                () -> new ToolDiscovery.Invocation(new JSONObject())).getMessage().contains("tool name"));
        for (Object name : Arrays.asList(JSONObject.NULL, "", "  ", 123)) {
            JSONObject input = new JSONObject().put("name", name);
            assertTrue(assertThrows(IllegalArgumentException.class,
                    () -> new ToolDiscovery.Invocation(input)).getMessage().contains("tool name"));
        }
        for (Object arguments : Arrays.asList(new JSONArray(), "{}", 123)) {
            JSONObject input = new JSONObject().put("name", "read_screen").put("arguments", arguments);
            assertTrue(assertThrows(IllegalArgumentException.class,
                    () -> new ToolDiscovery.Invocation(input)).getMessage().contains("JSON object"));
        }
    }

    @Test
    public void programmingPromptKeepsSafetyAndOmitsDisabledTools() throws Exception {
        ToolPrompt prompt = new ToolPrompt(tools("confirm", "ask", "team", "team_change", "team_start",
                "save_to_downloads", "phone_shell", "run_on_computer"), true, null);
        String agent = prompt.agent(template());
        assertTrue(agent.contains("[BUDDY_USER_UPDATE]"));
        assertTrue(agent.contains("Call confirm with the exact text or action"));
        for (String text : Arrays.asList(agent, prompt.mcp())) {
            assertTrue(text.contains("describe_tools"));
            assertTrue(text.contains("call_tool"));
            assertTrue(text.contains("save_to_downloads"));
            for (String disabled : Arrays.asList("read_screen", "browser_open", "browser_*", "schedule_message",
                    "add_notification_rule", "update_buddy", "subagents")) {
                assertFalse(disabled, text.contains(disabled));
            }
        }
    }

    @Test
    public void enabledToolsSelectPromptModules() throws Exception {
        ToolPrompt prompt = new ToolPrompt(tools("confirm", "ask", "read_screen", "browser_read",
                "schedule_message", "add_notification_rule", "update_buddy"), false, null);
        for (String text : Arrays.asList(prompt.agent(template()), prompt.mcp())) {
            for (String enabled : Arrays.asList("read_screen", "browser_*", "schedule_message",
                    "add_notification_rule", "update_buddy")) {
                assertTrue(enabled, text.contains(enabled));
            }
            assertFalse(text.contains("describe_tools"));
        }
    }

    @Test
    public void liteKeepsGroupLoadingUnlessOnDemandIsSelected() throws Exception {
        Sessions.Session chat = new Sessions.Session("test", "opencode");
        chat.lite = true;
        JSONArray enabled = tools("confirm", "ask", "read_screen", "screenshot", "browser_open");
        enabled.getJSONObject(2).getJSONObject("inputSchema").getJSONObject("properties")
                .put("screen", Tools.strProp("Screen"));
        ToolPrompt lite = new ToolPrompt(enabled, false, chat);
        assertTrue(ToolDiscovery.names(lite.schema).contains(Lite.MORE));
        assertFalse(ToolDiscovery.names(lite.schema).contains("screenshot"));
        assertFalse(lite.schema.getJSONObject(2).getJSONObject("inputSchema").getJSONObject("properties").has("screen"));
        chat.liteGroups.add("screen");
        assertTrue(ToolDiscovery.names(new ToolPrompt(enabled, false, chat).schema).contains("screenshot"));
        ToolPrompt discovery = new ToolPrompt(enabled, true, chat);
        assertFalse(ToolDiscovery.names(discovery.schema).contains(Lite.MORE));
        assertTrue(ToolDiscovery.names(discovery.schema).contains(ToolDiscovery.DESCRIBE));
    }

    private static JSONArray tools(String... names) throws Exception {
        JSONArray tools = new JSONArray();
        for (String name : names) tools.put(Tools.tool(name, name + " description", new JSONObject()));
        return tools;
    }

    private static Map<String, String> template() throws Exception {
        Path assets = Paths.get("../linux");
        Map<String, String> sections = ToolPrompt.parse(read(assets.resolve("system-prompt.md")));
        sections.put("browser", read(assets.resolve("browser-prompt.md")));
        return sections;
    }

    private static String read(Path file) throws Exception {
        return new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
    }
}
