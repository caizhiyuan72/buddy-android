package app.buddy.assistant;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.HashSet;
import java.util.Set;
import java.util.StringJoiner;

/** Discovery and dispatch schemas for chats that opt in to on-demand tools. */
final class ToolDiscovery {
    static final String DESCRIBE = "describe_tools";
    static final String CALL = "call_tool";

    private ToolDiscovery() {}

    static JSONArray available(JSONArray enabled, boolean connected) throws JSONException {
        if (connected) return enabled;
        JSONArray available = new JSONArray();
        for (int i = 0; i < enabled.length(); i++) {
            JSONObject tool = enabled.getJSONObject(i);
            String name = tool.getString("name");
            if (!ToolSwitch.usableWithAccessibility(name, false)) continue;
            if ("ask".equals(name)) {
                tool = new JSONObject(tool.toString());
                tool.getJSONObject("inputSchema").getJSONObject("properties").remove("highlight");
            }
            available.put(tool);
        }
        return available;
    }

    static JSONArray schema(JSONArray enabled, boolean hasTeam) throws JSONException {
        JSONArray tools = new JSONArray();
        for (int i = 0; i < enabled.length(); i++) {
            JSONObject tool = enabled.getJSONObject(i);
            String name = tool.getString("name");
            if (ToolSwitch.LOCKED.contains(name) || (hasTeam && "team".equals(name))) tools.put(tool);
        }
        tools.put(Tools.tool(DESCRIBE, "Find enabled Buddy tools. With no filters, returns their grouped names. "
                + "With filters, returns descriptions and input schemas.",
                Tools.props().put("group", Tools.strProp("Optional group name from the directory"))
                        .put("names", new JSONObject().put("type", "array")
                                .put("items", new JSONObject().put("type", "string"))
                                .put("description", "Optional exact tool names"))));
        tools.put(Tools.tool(CALL, "Call an enabled Buddy tool using the arguments from describe_tools.",
                Tools.props().put("name", Tools.strProp("Exact tool name"))
                        .put("arguments", new JSONObject().put("type", "object")
                                .put("additionalProperties", true)
                                .put("description", "Arguments for that tool. Omit for tools that take none.")),
                "name"));
        return tools;
    }

    static Set<String> names(JSONArray tools) throws JSONException {
        Set<String> names = new HashSet<>();
        for (int i = 0; i < tools.length(); i++) names.add(tools.getJSONObject(i).getString("name"));
        return names;
    }

    static String directory(Set<String> enabled) {
        StringJoiner lines = new StringJoiner("\n");
        for (String[] group : ToolSwitch.GROUPS) {
            StringJoiner names = new StringJoiner(", ");
            for (int i = 1; i < group.length; i++) {
                if (enabled.contains(group[i])) names.add(group[i]);
            }
            if (names.length() > 0) lines.add(group[0] + ": " + names);
        }
        return lines.toString();
    }

    static String describe(JSONArray enabled, JSONObject args) throws JSONException {
        String group = !args.isNull("group") ? args.getString("group").trim() : "";
        JSONArray requested = args.optJSONArray("names");
        boolean filterNames = requested != null && requested.length() > 0;
        if (group.isEmpty() && !filterNames) return directory(names(enabled));
        Set<String> names = new HashSet<>();
        for (int i = 0; requested != null && i < requested.length(); i++) names.add(requested.getString(i));
        Set<String> grouped = new HashSet<>();
        for (String[] row : ToolSwitch.GROUPS) {
            if (row[0].equals(group)) {
                for (int i = 1; i < row.length; i++) grouped.add(row[i]);
                break;
            }
        }
        JSONArray matches = new JSONArray();
        for (int i = 0; i < enabled.length(); i++) {
            JSONObject tool = enabled.getJSONObject(i);
            String name = tool.getString("name");
            if ((group.isEmpty() || grouped.contains(name)) && (!filterNames || names.contains(name))) {
                matches.put(tool);
            }
        }
        return matches.toString();
    }

    static final class Invocation {
        final String name;
        final JSONObject arguments;

        Invocation(JSONObject input) {
            Object target = input.opt("name");
            if (!(target instanceof String) || ((String) target).trim().isEmpty()) {
                throw new IllegalArgumentException("call_tool requires a non-empty tool name in 'name'.");
            }
            name = ((String) target).trim();
            JSONObject supplied = input.optJSONObject("arguments");
            if (supplied == null && !input.isNull("arguments")) {
                throw new IllegalArgumentException("call_tool 'arguments' must be a JSON object.");
            }
            arguments = supplied == null ? new JSONObject() : supplied;
        }
    }

    static String instructions(Set<String> enabled) {
        return "Enabled Buddy tools by group\n" + directory(enabled)
                + "\nCall describe_tools with a group or names to get the argument schema before using a tool."
                + "\nThen use call_tool with the exact name and arguments for tools without a direct entry.";
    }
}
