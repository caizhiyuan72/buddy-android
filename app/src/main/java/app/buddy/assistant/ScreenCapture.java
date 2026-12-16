package app.buddy.assistant;

import android.content.Context;
import android.graphics.Bitmap;
import android.widget.Toast;

/** Optional capture backend. Only queried by a screen turn inside Buddy's existing screenshot tool. */
final class ScreenCapture {
    interface Backend {
        boolean granted();
        boolean ask();
        void bind(Context context);
        void unbind();
        Bitmap frame() throws Exception;
    }

    private static Backend load() {
        try {
            return (Backend) Class.forName("app.buddy.assistant.ShizukuFrames").getDeclaredConstructor().newInstance();
        } catch (Exception | LinkageError missing) { return null; }
    }

    private static final Backend backend = load();
    private static volatile boolean enabled, warned;
    static boolean installed() { return backend != null; }
    static boolean enabled() { return enabled; }
    static boolean permitted() {
        try { return installed() && backend.granted(); }
        catch (RuntimeException e) { return false; }
    }
    static boolean request() {
        try { return installed() && backend.ask(); }
        catch (RuntimeException e) { return false; }
    }
    static void connect(Context c) {
        if (!enabled && permitted()) {
            try { backend.bind(c); enabled = true; warned = false; }
            catch (RuntimeException e) { Toast.makeText(c, R.string.screen_fallback, Toast.LENGTH_SHORT).show(); }
        }
    }
    static void release() {
        if (!enabled) return;
        enabled = false;
        try { backend.unbind(); } catch (RuntimeException ignored) {}
    }

    static Bitmap frame(Context context, ScreenTurn turn) {
        if (!enabled || turn == null || turn.stopped() || Triggers.locked(context)) return null;
        try {
            if (permitted()) {
                Bitmap image = backend.frame();
                if (image != null) return image;
            }
        } catch (Exception ignored) {}
        if (!warned) {
            warned = true;
            context.getMainExecutor().execute(() -> Toast.makeText(context,
                    R.string.screen_fallback, Toast.LENGTH_SHORT).show());
        }
        return null;
    }
}
