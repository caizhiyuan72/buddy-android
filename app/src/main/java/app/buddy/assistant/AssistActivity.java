package app.buddy.assistant;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

/** Opens Buddy from Android’s digital assistant gesture. */
public final class AssistActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        // exported, as the system needs: only while the user has picked Buddy as the assistant app does it answer, because
        // Android lets any app launch the selected assistant
        android.app.role.RoleManager roles = getSystemService(android.app.role.RoleManager.class);
        if (roles == null || !roles.isRoleHeld(android.app.role.RoleManager.ROLE_ASSISTANT)) {
            finish();
            return;
        }
        // the user's choice (issue #80): not from the lock screen or standby, where power is held by accident
        android.app.KeyguardManager lock = getSystemService(android.app.KeyguardManager.class);
        android.os.PowerManager pm = getSystemService(android.os.PowerManager.class);
        // (a dark screen too: with no lock set, or in the minutes before the lock comes on, the keyguard says "unlocked")
        if (Prefs.assistUnlockedOnly(this) && ((lock != null && lock.isKeyguardLocked()) || (pm != null && !pm.isInteractive()))) {
            finish();
            return;
        }
        BuddyService svc = BuddyService.get();
        Bubble bubble = svc == null ? null : svc.bubble();
        if (bubble != null) bubble.assist();
        else startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        finish();
    }
}
