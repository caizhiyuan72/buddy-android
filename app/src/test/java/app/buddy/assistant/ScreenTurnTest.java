package app.buddy.assistant;

import org.junit.After;
import org.junit.Test;
import static org.junit.Assert.*;

public class ScreenTurnTest {
    @After public void reset() { ScreenTurn.end("a"); ScreenTurn.end("b"); }

    @Test public void protectInstalledAndOriginalApprovalScreens() {
        assertTrue(Guard.buddyPackage("app.buddy.assistant.screen", "app.buddy.assistant"));
        assertTrue(Guard.buddyPackage("app.buddy.assistant", "app.buddy.assistant.screen"));
        assertTrue(Guard.buddyPackage("custom.buddy", "custom.buddy"));
        assertFalse(Guard.buddyPackage("com.android.settings", "custom.buddy"));
        assertFalse(Guard.buddyPackage(null, null));
    }

    @Test public void guideCannotDrive() {
        ScreenTurn t = ScreenTurn.begin("a", true);
        for (String name : new String[]{"point_out", "read_screen", "screenshot", "wait_for"})
            assertTrue(name, t.allows(name));
        for (String name : new String[]{"tap", "swipe", "press", "type_text", "do_steps", "team",
                "routine", "open_app", "confirm", "scroll", "find", "collect"}) assertFalse(name, t.allows(name));
    }

    @Test public void oneTaskPerChatAndStopIsLocal() {
        ScreenTurn t = ScreenTurn.begin("a", false);
        assertNull(ScreenTurn.begin("a", true));
        ScreenTurn b = ScreenTurn.begin("b", true);
        assertTrue(t.allows("tap"));
        assertTrue(t.allows("confirm"));
        assertFalse(t.allows("phone_shell"));
        assertFalse(t.allows("future_tool"));
        t.cancel();
        assertFalse(t.allows("screenshot"));
        assertFalse(t.allows("tap"));
        assertTrue(b.allows("read_screen"));
        ScreenTurn.end("a");
        assertNull(ScreenTurn.get("a"));
        assertNull(ScreenTurn.get(null));
        assertNotNull(ScreenTurn.begin("a", true));
    }

    @Test public void modeAndRequestAreExplicit() {
        String request = "指出深色模式开关，不要点击";
        String guide = ScreenTurn.begin("a", true).prompt(request);
        assertTrue(guide.contains("point_out"));
        assertTrue(guide.endsWith(request));
        assertTrue(ScreenTurn.begin("b", false).prompt("go").contains("Use confirm"));
    }
}
