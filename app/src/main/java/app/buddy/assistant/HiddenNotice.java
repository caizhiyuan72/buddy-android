package app.buddy.assistant;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** The "Buddy is hidden" notification shown after the bubble is dragged away, and its actions. */
public final class HiddenNotice extends BroadcastReceiver {
    private static final String CHANNEL = "bubble_hidden";
    private static final int ID = 1;
    static final String ACTION_SHOW = "app.buddy.assistant.SHOW_BUBBLE";
    /** Resume, on the notice of a bubble hidden while a task was paused (issue #72). */
    static final String ACTION_RESUME = "app.buddy.assistant.RESUME_HIDDEN";

    static void show(Context c) {
        cancel(c);
    }

    static void show(Context c, boolean paused) {
        cancel(c);
    }

    /** Floating bubble has been removed, so no hidden-bubble notification is shown. */
    static void pauseEnded(Context c) {
        cancel(c);
    }

    static void cancel(Context c) {
        c.getSystemService(NotificationManager.class).cancel(ID);
    }

    @Override
    public void onReceive(Context c, Intent intent) {
        if (ControlIndicator.ACTION_STOP.equals(intent.getAction())) {
            BuddyService s = BuddyService.get();
            if (s != null) s.takeBackControl();
            return;
        }
        if (WorkNotice.ACTION_STOP.equals(intent.getAction())) { // Stop on "working in the background"
            // only the outside sessions when they were all it named (a chat on the real screen has its own Stop)
            if (!intent.getBooleanExtra(WorkNotice.EXTRA_OUTSIDE_ONLY, false)) ChatHub.get(c).stopAll();
            BuddyService s = BuddyService.get(); // and the sessions from outside Buddy working on the phone
            String[] named = intent.getStringArrayExtra(WorkNotice.EXTRA_OUTSIDE); // the ones it named
            if (s != null && named != null) for (String k : named) Background.stopOutside(s, k);
            return;
        }
        if (LinuxFiles.ACTION_CANCEL.equals(intent.getAction())) { // Cancel on "Sending … to Linux tools"
            LinuxFiles.cancel(null);
            return;
        }
        if (CodexLive.ACTION_END.equals(intent.getAction())) { // the live voice notification's End
            CodexLive.end(null);
            return;
        }
        if (AutoPause.ACTION_RESUME.equals(intent.getAction())) { // "Call ended": resume the paused task
            BuddyService s = BuddyService.get();
            if (s != null) s.resumeFromShade();
            AutoPause.cancelCallEnded(c); // also when it had ended already
            return;
        }
        if (ACTION_RESUME.equals(intent.getAction())) {
            BuddyService s = BuddyService.get();
            if (s != null && s.paused()) s.resumeFromShade();
            cancel(c);
            return;
        }
        if (ACTION_SHOW.equals(intent.getAction())) {
            cancel(c);
        }
    }
}
