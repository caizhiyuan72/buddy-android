package app.buddy.assistant;

import android.content.Intent;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import static app.buddy.assistant.Ui.*;

/** A foreground-only, explicitly started bar. No stored session or ambient recording. */
final class ScreenBar implements ChatHub.Listener {
    private static ScreenBar active;
    private final BuddyService service;
    private final ChatHub hub;
    private final Sessions.Session session;
    private final WindowManager wm;
    private final WindowManager.LayoutParams params;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final LinearLayout bar;
    private final TextView state, stop;
    private boolean pending, hidden, editing, waiting;
    private int run = -1, ticket;
    private String result;
    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            if (active != ScreenBar.this) return;
            paint();
            if (active == ScreenBar.this) main.postDelayed(this, 500);
        }
    };

    private ScreenBar(BuddyService s, Sessions.Session chat) {
        service = s;
        hub = ChatHub.get(s);
        session = chat;
        wm = s.getSystemService(WindowManager.class);
        params = new WindowManager.LayoutParams(-2, -2, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_SECURE, PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.LEFT;
        params.x = dp(s, 14);
        params.y = dp(s, 90);
        bar = protect(row(s));
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackground(rounded(s, 0xF5192233, 26));
        bar.setElevation(dp(s, 6));
        bar.setPadding(dp(s, 3), dp(s, 2), dp(s, 3), dp(s, 2));
        TextView handle = item("⠿", 0xFF9FB3CF);
        handle.setContentDescription(s.getString(R.string.screen_drag));
        handle.setOnTouchListener(new View.OnTouchListener() {
            float dx, dy;
            @Override public boolean onTouch(View v, MotionEvent e) {
                if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    dx = e.getRawX() - params.x;
                    dy = e.getRawY() - params.y;
                } else if (e.getActionMasked() == MotionEvent.ACTION_MOVE && active == ScreenBar.this) {
                    android.graphics.Rect r = wm.getCurrentWindowMetrics().getBounds();
                    params.x = clamp((int) (e.getRawX() - dx), r.width() - bar.getWidth());
                    params.y = clamp((int) (e.getRawY() - dy), r.height() - bar.getHeight() - dp(s, 72));
                    wm.updateViewLayout(bar, params);
                }
                return true;
            }
        });
        state = item("", 0xFFBCF4E0);
        state.setMaxWidth(dp(s, 154));
        state.setOnClickListener(v -> openChat());
        TextView next = item("＋", 0xFFFFFFFF);
        next.setContentDescription(s.getString(R.string.screen_new));
        next.setOnClickListener(v -> {
            if (pending || session.running) { openChat(); return; }
            ScreenCommand.open(service, session.id);
        });
        stop = item("", 0xFFFFADB6);
        stop.setOnClickListener(v -> {
            if (pending || ownsRun()) cancel(); else close();
        });
    }

    private static int clamp(int x, int max) { return Math.max(0, Math.min(x, max)); }

    private TextView item(String label, int color) {
        TextView t = text(service, label, 14, color);
        t.setSingleLine();
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setGravity(Gravity.CENTER);
        t.setMinimumWidth(dp(service, 40));
        t.setPadding(dp(service, 6), 0, dp(service, 6), 0);
        bar.addView(t, new LinearLayout.LayoutParams(-2, dp(service, 44)));
        return t;
    }

    private void openChat() {
        service.startActivity(new Intent(service, ChatActivity.class).putExtra("id", session.id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    private boolean ownsRun() {
        return session.running && run == session.runId && ScreenTurn.get(session.id) != null;
    }

    private void paint() {
        if (hub.sessions.find(session.id) != session || session.background) { close(); return; }
        BuddyRuntime runtime = BuddyRuntime.get();
        waiting = runtime != null && runtime.bubble() != null && runtime.bubble().waitingIn(session);
        String line = service.getString(R.string.screen_ready);
        if (waiting) line = service.getString(R.string.screen_waiting);
        else if (pending) line = service.getString(R.string.screen_starting);
        else if (session.running) line = session.status.isEmpty() ? session.brainName() : session.status;
        else if (result != null) line = result;
        if (!line.contentEquals(state.getText())) state.setText(line);
        String action = service.getString(pending || ownsRun() ? R.string.screen_stop : R.string.screen_exit);
        if (!action.contentEquals(stop.getText())) stop.setText(action);
        bar.setVisibility(hidden || editing || Screen.anyOpen() ? View.INVISIBLE : View.VISIBLE);
    }

    @Override public void onChatsChanged() { if (active == this) paint(); }
    @Override public void onMessage(Sessions.Session s, Sessions.Msg m) {
        if (session == s && run == s.runId && (m.kind == Bubble.Kind.BUDDY || m.kind == Bubble.Kind.ERROR))
            result = m.text;
    }

    static void passThrough(boolean hide) {
        if (active != null) { active.hidden = hide; active.paint(); }
    }

    static void editing(boolean on) {
        if (active != null) { active.editing = on; active.paint(); }
    }

    static boolean start(Sessions.Session session, String input, boolean guide, boolean shizuku) {
        BuddyService svc = BuddyService.current();
        if (svc == null || session.running || session.background || session.team != null
                || !session.parent.isEmpty() || (active != null && (active.pending || active.ownsRun()))) return false;
        if (active != null && active.session != session) close();
        if (active == null) {
            ScreenBar b = new ScreenBar(svc, session);
            try { b.wm.addView(b.bar, b.params); } catch (RuntimeException e) { return false; }
            active = b;
            b.hub.addListener(b);
            b.main.post(b.refresh);
        }
        active.queue(input, guide, shizuku);
        return true;
    }

    private void queue(String input, boolean guide, boolean shizuku) {
        final int expected = ++ticket;
        pending = true;
        result = null;
        if (shizuku) ScreenCapture.connect(service);
        else ScreenCapture.release();
        // Let the command window and keyboard leave before the first read. Never run on Buddy's own screen.
        main.postDelayed(() -> {
            if (!pending || active != this || ticket != expected) return;
            pending = false;
            if (Screen.anyOpen() || Triggers.locked(service) || session.running || BuddyService.current() != service) {
                result = service.getString(R.string.screen_retry);
            } else {
                result = hub.sendScreen(session, input, guide);
                if (result == null) run = session.runId;
            }
            if (result != null) Toast.makeText(service, result, Toast.LENGTH_LONG).show();
            paint();
        }, 700);
    }

    private void cancel() {
        ++ticket;
        pending = false;
        if (ownsRun()) hub.stop(session);
        result = service.getString(R.string.screen_stopped);
        BuddyRuntime runtime = BuddyRuntime.get();
        if (runtime != null && (ownsRun() || session.runId == run)) runtime.clearMarks();
        if (active == this) paint();
    }

    static void close() {
        ScreenBar b = active;
        if (b == null) return;
        active = null;
        b.hub.removeListener(b);
        b.main.removeCallbacksAndMessages(null);
        b.cancel();
        ScreenCapture.release();
        try { b.wm.removeViewImmediate(b.bar); } catch (IllegalArgumentException ignored) {}
    }
}
