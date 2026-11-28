package app.buddy.assistant;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.format.DateUtils;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * How much of the plan is used: the 5-hour and weekly windows from Claude Code's rate_limit_event (and Codex's, which
 * buddy-run reads from Codex's session log and passes on in the same form), kept per agent and account (another account's numbers never show after a sign-in change). Scheduled tasks and rules spend the plan
 * unattended, so a chat says once per window when it passes 80% and 95%.
 */
final class Usage {
    private static final String FIVE = "five_hour", WEEK = "seven_day";
    private static final String AGY = "agy";
    private static final String AGY_LOGIN = "root/.gemini/antigravity-cli/antigravity-oauth-token";

    private Usage() {
    }

    private static SharedPreferences sp(Context c, String agent) {
        return c.getSharedPreferences("usage_" + agent, Context.MODE_PRIVATE);
    }

    /** The agents that report their plan's limits (the others' tools don't say). */
    static boolean reports(String agent) {
        return "claude".equals(agent) || "codex".equals(agent) || AGY.equals(agent);
    }

    /**
     * A rate_limit_event from Claude Code: {rate_limit_info: {unifiedWindows: {five_hour|seven_day: {utilization,
     * resetsAt}}}}, utilization a fraction (or a percent), resetsAt Unix seconds. Returns the warning to show in the
     * chat, or null.
     */
    static String onEvent(Context c, String agent, JSONObject ev) {
        if (!reports(agent) || AGY.equals(agent)) return null;
        JSONObject info = ev.optJSONObject("rate_limit_info");
        JSONObject windows = info == null ? null : info.optJSONObject("unifiedWindows");
        if (windows == null) return null;
        SharedPreferences.Editor e = sp(c, agent).edit().putString("email", Account.of(agent).email)
                .putLong("at", System.currentTimeMillis());
        String warning = null;
        for (String w : new String[]{FIVE, WEEK}) {
            JSONObject o = windows.optJSONObject(w);
            if (o == null || !o.has("utilization")) continue;
            double u = o.optDouble("utilization", 0);
            int pct = (int) Math.round(u > 1 ? u : u * 100);
            long reset = o.optLong("resetsAt", 0) * 1000;
            e.putInt(w, pct).putLong(w + "_reset", reset);
            // once per window and level (80, then 95): the window's reset time tells windows apart
            int level = pct >= 95 ? 95 : pct >= 80 ? 80 : 0;
            String last = sp(c, agent).getString(w + "_warned", "");
            int warned = last.startsWith(reset + ":") ? Integer.parseInt(last.substring(last.indexOf(':') + 1)) : 0;
            if (level > warned) {
                e.putString(w + "_warned", reset + ":" + level);
                if (warning == null) warning = c.getString(FIVE.equals(w) ? R.string.usage_warn_five
                        : R.string.usage_warn_week, pct, when(c, reset));
            }
        }
        e.apply();
        return warning;
    }

    /** "5-hour 62% · resets 16:40 / weekly 30% · resets Fri 09:00" for the signed-in account, or null when not known. */
    static String line(Context c, String agent) {
        if (AGY.equals(agent)) {
            List<String> lines = new ArrayList<>();
            for (Group group : agyGroups(c)) {
                List<String> labels = new ArrayList<>();
                for (Window window : group.windows) labels.add(window.remainingLine(c));
                lines.add(group.label(c) + " · " + android.text.TextUtils.join(" · ", labels));
            }
            return lines.isEmpty() ? null : android.text.TextUtils.join("\n", lines);
        }
        return text(c, agent, false);
    }

    /** "5h 62% · week 30%", for under a chat's title, or null when not known. */
    static String shortLine(Context c, String agent) {
        if (AGY.equals(agent)) {
            int used = peak(c, agent);
            return used < 0 ? null : c.getString(R.string.agy_usage_min_remaining, 100 - used);
        }
        return text(c, agent, true);
    }

    /** The higher of the two windows' use (percent), or -1 when not known. */
    static int peak(Context c, String agent) {
        if (!reports(agent)) return -1;
        if (AGY.equals(agent)) {
            int max = -1;
            for (Group group : agyGroups(c)) {
                for (Window window : group.windows) max = Math.max(max, 100 - window.remaining);
            }
            return max;
        }
        SharedPreferences p = sp(c, agent);
        if (!p.contains("at") || !Account.of(agent).email.equals(p.getString("email", ""))) return -1;
        int max = -1;
        for (String w : new String[]{FIVE, WEEK}) {
            if (p.contains(w) && p.getLong(w + "_reset", 0) >= System.currentTimeMillis()) max = Math.max(max, p.getInt(w, 0));
        }
        return max;
    }

    private static String text(Context c, String agent, boolean brief) {
        if (!reports(agent)) return null;
        SharedPreferences p = sp(c, agent);
        if (!p.contains("at") || !Account.of(agent).email.equals(p.getString("email", ""))) return null;
        StringBuilder b = new StringBuilder();
        for (String w : new String[]{FIVE, WEEK}) {
            long reset = p.getLong(w + "_reset", 0);
            if (!p.contains(w) || reset < System.currentTimeMillis()) continue; // a window that ended says nothing now
            if (b.length() > 0) b.append(brief ? " · " : " / ");
            boolean five = FIVE.equals(w);
            b.append(brief ? c.getString(five ? R.string.usage_five_short : R.string.usage_week_short, p.getInt(w, 0))
                    : c.getString(five ? R.string.usage_five : R.string.usage_week, p.getInt(w, 0), when(c, reset)));
        }
        return b.length() == 0 ? null : b.toString();
    }

    /** The reset time in the phone's format: the time today, otherwise with the weekday. */
    private static String when(Context c, long t) {
        int flags = DateUtils.FORMAT_SHOW_TIME;
        if (!DateUtils.isToday(t)) flags |= DateUtils.FORMAT_SHOW_WEEKDAY | DateUtils.FORMAT_ABBREV_WEEKDAY;
        return DateUtils.formatDateTime(c, t, flags);
    }

    private static SharedPreferences agyPrefs(Context c) {
        return sp(c, AGY);
    }

    /** Match buddy-run's account key even when AGY has no email. The credential itself stays in Linux. */
    static String agyAccount(Context c) {
        File login = new File(Linux.root(c), AGY_LOGIN);
        try {
            if (!login.isFile() || login.length() > 64 * 1024) return "";
            JSONObject auth = new JSONObject(new String(Files.readAllBytes(login.toPath()), StandardCharsets.UTF_8));
            String identity = stringIdentity(auth, "id_token_email");
            if (identity.isEmpty()) {
                JSONObject token = auth.optJSONObject("token");
                identity = stringIdentity(token, "refresh_token");
            }
            if (identity.isEmpty()) return "";
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(identity.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) hex.append(Character.forDigit((b & 0xff) >>> 4, 16))
                    .append(Character.forDigit(b & 0xf, 16));
            return hex.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private static String stringIdentity(JSONObject source, String field) {
        if (source == null || source.isNull(field)) return "";
        Object value = source.opt(field);
        return value instanceof String ? (String) value : "";
    }

    static boolean saveAgy(Context c, JSONObject event, List<String> warnings) {
        String account = event.optString("account");
        JSONArray groups = event.optJSONArray("groups");
        if (account.isEmpty() || !account.equals(agyAccount(c))) return false;
        List<Group> parsed = parseGroups(groups);
        if (parsed.isEmpty()) return false;
        SharedPreferences prefs = agyPrefs(c);
        SharedPreferences.Editor edit = prefs.edit().putString("account", account).putString("groups", groups.toString())
                .putLong("at", System.currentTimeMillis());
        if (warnings != null) {
            for (Group group : parsed) for (Window window : group.windows) {
                if (window.resetAt <= 0) continue;
                int used = 100 - window.remaining;
                int level = used >= 95 ? 95 : used >= 80 ? 80 : 0;
                if (level == 0) continue;
                String key = "warned:" + account + ":" + group.name + ":" + (window.fiveHours ? FIVE : WEEK);
                String reset = window.resetAt + ":";
                String previous = prefs.getString(key, "");
                if (previous.equals(reset + "95") || (level == 80 && previous.equals(reset + "80"))) continue;
                edit.putString(key, reset + level);
                warnings.add(group.label(c) + " · " + c.getString(window.fiveHours ? R.string.usage_warn_five
                        : R.string.usage_warn_week, used, when(c, window.resetAt)));
            }
        }
        edit.apply();
        return true;
    }

    private static SharedPreferences currentAgy(Context c) {
        SharedPreferences prefs = agyPrefs(c);
        String account = agyAccount(c);
        return !account.isEmpty() && account.equals(prefs.getString("account", "")) ? prefs : null;
    }

    static long agyUpdatedAt(Context c) {
        SharedPreferences prefs = currentAgy(c);
        return prefs == null ? 0 : prefs.getLong("at", 0);
    }

    static List<Group> agyGroups(Context c) {
        SharedPreferences prefs = currentAgy(c);
        if (prefs != null) {
            try {
                return parseGroups(new JSONArray(prefs.getString("groups", "[]")));
            } catch (org.json.JSONException ignored) {
            }
        }
        return new ArrayList<>();
    }

    static final class Group {
        final String name;
        final List<Window> windows = new ArrayList<>();

        Group(String name) {
            this.name = name;
        }

        String label(Context c) {
            if ("Gemini Models".equalsIgnoreCase(name)) return c.getString(R.string.agy_usage_gemini);
            if ("Claude and GPT models".equalsIgnoreCase(name)) return c.getString(R.string.agy_usage_claude_gpt);
            return name;
        }
    }

    static final class Window {
        final boolean fiveHours;
        final int remaining;
        final long resetAt;

        Window(boolean fiveHours, int remaining, long resetAt) {
            this.fiveHours = fiveHours;
            this.remaining = remaining;
            this.resetAt = resetAt;
        }

        String remainingLine(Context c) {
            return c.getString(fiveHours ? R.string.agy_usage_five : R.string.agy_usage_week, remaining);
        }

        String resetLine(Context c) {
            return resetAt > 0 ? c.getString(R.string.agy_usage_reset, timestamp(c, resetAt)) : null;
        }
    }

    static String timestamp(Context c, long time) {
        return DateUtils.formatDateTime(c, time, DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_ABBREV_MONTH
                | DateUtils.FORMAT_SHOW_TIME);
    }

    private static List<Group> parseGroups(JSONArray entries) {
        List<Group> groups = new ArrayList<>();
        for (int i = 0; entries != null && i < entries.length(); i++) {
            JSONObject entry = entries.optJSONObject(i);
            if (entry == null || entry.optString("name").isEmpty()) continue;
            Group group = new Group(entry.optString("name"));
            JSONArray buckets = entry.optJSONArray("buckets");
            for (int j = 0; buckets != null && j < buckets.length(); j++) {
                JSONObject bucket = buckets.optJSONObject(j);
                if (bucket == null) continue;
                String window = bucket.optString("window");
                if (!"5h".equals(window) && !"weekly".equals(window)) continue;
                double fraction = bucket.optDouble("remaining_fraction");
                if (!Double.isFinite(fraction) || fraction < 0 || fraction > 1) continue;
                long resetAt = 0;
                try {
                    resetAt = Instant.parse(bucket.optString("reset_time")).toEpochMilli();
                } catch (java.time.DateTimeException | ArithmeticException ignored) {
                }
                group.windows.add(new Window("5h".equals(window), (int) Math.round(fraction * 100), resetAt));
            }
            group.windows.sort((a, b) -> Boolean.compare(b.fiveHours, a.fiveHours));
            if (!group.windows.isEmpty()) groups.add(group);
        }
        return groups;
    }
}
