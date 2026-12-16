package app.buddy.assistant;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import static app.buddy.assistant.Ui.*;

/** A visible activity owns the mic. Partial or final transcripts never submit themselves. */
public final class ScreenCommand extends Activity {
    private Sessions.Session chat;
    private EditText request;
    private Button talk;
    private CheckBox accelerated;
    private int generation;
    private boolean recording;
    private static final int MIC = 735;

    static void open(Context c, String chat) {
        Intent i = new Intent(c, ScreenCommand.class).putExtra("id", chat);
        if (!(c instanceof Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_MULTIPLE_TASK);
        c.startActivity(i);
    }

    @Override protected void onCreate(Bundle state) {
        Theme.apply(this);
        super.onCreate(state);
        Theme.load(this);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        chat = ChatHub.get(this).sessions.find(getIntent().getStringExtra("id"));
        if (chat == null) { finish(); return; }
        LinearLayout body = protect(column(this));
        int pad = dp(this, 20);
        body.setPadding(pad, pad, pad, pad);
        body.setBackground(rounded(this, BG, 22));
        body.addView(title(this, getString(R.string.screen_title), 20));
        body.addView(text(this, chat.brainName() + "  ·  " + Models.chip(chat), 13, ACCENT_TEXT));
        TextView tips = text(this, getString(R.string.screen_tips), 13, TEXT2);
        tips.setPadding(0, dp(this, 10), 0, dp(this, 14));
        body.addView(tips);
        request = new EditText(this);
        request.setTextColor(TEXT);
        request.setTextSize(16);
        request.setMinLines(2);
        request.setMaxLines(5);
        request.setHint(R.string.screen_hint);
        request.setHintTextColor(MUTED);
        request.setBackground(rounded(this, CARD2, 12));
        int p = dp(this, 12);
        request.setPadding(p,p,p,p);
        if (state != null) request.setText(state.getString("draft", ""));
        body.addView(request, full());
        talk = button(this, getString(R.string.screen_voice), false);
        talk.setOnClickListener(v -> voice());
        body.addView(talk, full());
        accelerated = new CheckBox(this);
        accelerated.setTextColor(TEXT2);
        accelerated.setText(R.string.screen_shizuku);
        accelerated.setVisibility(ScreenCapture.installed() ? View.VISIBLE : View.GONE);
        accelerated.setChecked(ScreenCapture.enabled());
        accelerated.setOnClickListener(v -> {
            if (accelerated.isChecked() && !ScreenCapture.permitted()) {
                accelerated.setChecked(false);
                if (ScreenCapture.request()) tip(R.string.screen_grant); else tip(R.string.screen_missing);
            }
        });
        body.addView(accelerated, full());
        LinearLayout buttons = row(this);
        Button guide = button(this, getString(R.string.screen_guide), false);
        guide.setOnClickListener(v -> submit(true));
        buttons.addView(guide, weight1());
        Button act = button(this, getString(R.string.screen_act), true);
        act.setOnClickListener(v -> submit(false));
        LinearLayout.LayoutParams margin = weight1();
        margin.setMarginStart(dp(this, 8));
        buttons.addView(act, margin);
        body.addView(buttons, full());
        ScrollView scroll = new ScrollView(this);
        scroll.addView(body);
        setContentView(scroll);
        getWindow().setLayout(Math.min(dp(this, 440), getResources().getDisplayMetrics().widthPixels - dp(this, 24)), -2);
    }

    private void submit(boolean guide) {
        String text = request.getText().toString().trim();
        if (recording || text.isEmpty()) { tip(R.string.screen_review); return; }
        if (!BuddyService.connected()) { tip(R.string.screen_access); return; }
        if (!ScreenBar.start(chat, text, guide, accelerated.isChecked())) { tip(R.string.screen_busy); return; }
        moveTaskToBack(true);
        finish();
    }

    private void tip(int res) { Toast.makeText(this, res, Toast.LENGTH_LONG).show(); }

    private void voice() {
        if (recording) { Voice.finishListening(); return; }
        if (!Voice.micAllowed(this)) { Voice.askMic(this, MIC); return; }
        if (Voice.listening()) { tip(R.string.live_mic_busy); return; }
        final int key = ++generation;
        recording = true;
        talk.setText(R.string.screen_finish);
        String before = request.getText().toString().trim();
        String prefix = before.isEmpty() ? "" : before + " ";
        Voice.Listener listener = new Voice.Listener() {
            public void onPartial(String t) {
                if (generation == key) { request.setText(prefix + t); request.setSelection(request.length()); }
            }
            public void onFinal(String t) { onPartial(t); onEnd(null); }
            public void onEnd(String msg) {
                if (generation != key) return;
                generation++;
                recording = false;
                talk.setText(R.string.screen_voice);
                if (msg != null) Toast.makeText(ScreenCommand.this, msg, Toast.LENGTH_LONG).show();
            }
        };
        try {
            String err = Voice.listen(this, listener);
            if (err != null) listener.onEnd(err);
        } catch (RuntimeException e) {
            listener.onEnd(getString(R.string.voice_no_recognizer));
            Voice.stopListening();
        }
    }

    @Override public void onRequestPermissionsResult(int code, String[] names, int[] results) {
        super.onRequestPermissionsResult(code, names, results);
        if (code == MIC && Voice.micAllowed(this) && !isFinishing()) voice();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (request != null) out.putString("draft", request.getText().toString());
    }

    @Override protected void onStart() { super.onStart(); ScreenBar.editing(true); }
    @Override protected void onStop() {
        generation++;
        if (recording) { recording = false; Voice.stopListening(); talk.setText(R.string.screen_voice); }
        ScreenBar.editing(false);
        super.onStop();
    }
}
