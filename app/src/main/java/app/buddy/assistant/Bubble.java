package app.buddy.assistant;

import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Headless approval/question card coordinator.
 *
 * The floating overlay bubble has been removed so Buddy never draws a bubble window over other apps.
 * Confirmations and questions are still queued here and surfaced inline inside {@link ChatActivity},
 * in {@link MainActivity}'s waiting section, on paired web devices, and via {@link Triggers} notifications.
 */
final class Bubble implements ChatHub.Listener {
    enum Kind {
        USER, BUDDY, STEP, ERROR, NOTE
    }

    interface ConfirmCallback {
        /** approved: Approve/option vs Deny/Skip/Change. change: option picked, change requested, or null. */
        void onAnswer(boolean approved, String change);

        /** Called when a countdown card approves itself (default: regular approval). */
        default void onAutoApproved() {
            onAnswer(true, null);
        }
    }

    private static final class Card {
        final String text, chat;
        String key, from;
        final List<String> options;
        final ConfirmCallback cb;
        final boolean open;
        final int countdown;

        Card(String text, List<String> options, String chat, ConfirmCallback cb, boolean open, int countdown) {
            this.text = text;
            this.options = options;
            this.chat = chat;
            this.cb = cb;
            this.open = open;
            this.countdown = countdown;
        }
    }

    private final BuddyService svc;
    private final Handler main = new Handler(Looper.getMainLooper());
    private ChatHub hub;
    private Sessions sessions;

    private final ArrayDeque<Card> queued = new ArrayDeque<>();
    private Card shownCard;
    private ConfirmCallback pendingConfirm;
    private Sessions.Session cardChat;
    private boolean asking;
    private List<String> askOptions;
    private long countdownEnd;
    private long countdownLength;
    private Runnable voiceWait;

    private final Runnable countdownTick = new Runnable() {
        @Override
        public void run() {
            if (pendingConfirm == null || countdownEnd == 0) return;
            long left = countdownEnd - SystemClock.elapsedRealtime();
            if (left <= 0) {
                autoApprove();
                return;
            }
            main.postDelayed(this, Math.min(250L, left));
        }
    };

    Bubble(BuddyService svc) {
        this.svc = svc;
    }

    void show() {
        hub = ChatHub.get(svc);
        sessions = hub.sessions;
        hub.addListener(this);
        HiddenNotice.cancel(svc);
    }

    void remove() {
        if (hub != null) hub.removeListener(this);
        endCountdown();
        cancelVoiceWait();
        main.removeCallbacksAndMessages(null);
    }

    void onKeyboardTop(int top, int bottom) {
    }

    boolean dimming() {
        return false;
    }

    void onRotated() {
    }

    void expand() {
        if (cardChat != null) {
            openChat(cardChat);
            return;
        }
        openMain();
    }

    void collapse() {
    }

    void applyTheme() {
    }

    void applyFace() {
    }

    void replayFace() {
    }

    void onLauncherShown() {
    }

    void applyEnabled() {
    }

    void setControlling(boolean on) {
    }

    void onPauseChanged() {
    }

    void setLocked(boolean on) {
    }

    void setPassThrough(boolean on) {
    }

    void assist() {
        if (cardChat != null) {
            openChat(cardChat);
        } else if (sessions != null && sessions.current != null) {
            openChat(sessions.current);
        } else {
            openMain();
        }
    }

    void redrawLater(Sessions.Session ses) {
    }

    void onToolActivity(String tool) {
    }

    void setActivity(String text, String browserTab, String chat) {
    }

    void setStatus(String text) {
    }

    void onBrowserScreen() {
    }

    @Override
    public void onChatsChanged() {
    }

    @Override
    public void onMessage(Sessions.Session ses, Sessions.Msg msg) {
        if (msg.kind == Kind.BUDDY && (hub == null || !hub.onScreen(ses))) vibrate(30);
    }

    /** The approval being asked right now (shown inline in the chat screen too), or null. */
    String pendingConfirmText() {
        return pendingConfirm == null || shownCard == null ? null : shownCard.text;
    }

    /** The answers of the question being asked right now, or null when it's an approval (or nothing). */
    List<String> pendingOptions() {
        return pendingConfirm != null && asking ? askOptions : null;
    }

    /** The chat the waiting card belongs to (null: none, or another session). */
    Sessions.Session pendingChat() {
        return pendingConfirm == null ? null : cardChat;
    }

    /** An answer picked on the chat screen's inline question card. */
    void pickFromApp(String option) {
        if (pendingConfirm != null && asking) answerOption(option);
    }

    /** Answer from the chat screen's inline approval card. */
    void answerFromApp(boolean approved) {
        if (pendingConfirm != null) answerConfirm(approved);
    }

    /** "Change" from the chat screen's inline approval card. */
    void changeFromApp(String change) {
        if (pendingConfirm != null) answerChange(change);
    }

    void askConfirm(String summary, String chat, int countdown, ConfirmCallback cb, String key, String from) {
        showFrom(new Card(summary, null, chat, cb, true, countdown), key, from);
    }

    void askQuestion(String question, List<String> options, String chat, boolean handsOn, ConfirmCallback cb,
                     String key, String from) {
        showFrom(new Card(question, options, chat, cb, !handsOn, 0), key, from);
    }

    private void showFrom(Card c, String key, String from) {
        c.key = key;
        c.from = from;
        if (key != null && Background.outsideStopped(key) != null) {
            c.cb.onAnswer(false, null);
            return;
        }
        showCard(c);
    }

    /** The user stopped this outside session: its cards, shown or queued, are answered no. */
    void denyFrom(String key) {
        for (Card c : new ArrayList<>(queued)) {
            if (!key.equals(c.key)) continue;
            queued.remove(c);
            c.cb.onAnswer(false, null);
        }
        if (shownCard != null && key.equals(shownCard.key) && pendingConfirm == shownCard.cb) {
            ConfirmCallback cb = shownCard.cb;
            cancelConfirm(cb);
            cb.onAnswer(false, null);
        }
        notifyChanged();
    }

    private void startCountdown(int seconds) {
        countdownLength = seconds * 1000L;
        countdownEnd = SystemClock.elapsedRealtime() + countdownLength;
        main.removeCallbacks(countdownTick);
        countdownTick.run();
        notifyChanged();
    }

    /** The user stopped the countdown: the card now waits for them like any other. */
    void stopCountdown() {
        if (countdownEnd == 0) return;
        endCountdown();
        if (cardChat != null && hub != null) {
            hub.note(cardChat, Kind.STEP, svc.getString(R.string.card_note_countdown_stopped));
        }
        notifyChanged();
    }

    private void endCountdown() {
        countdownEnd = 0;
        countdownLength = 0;
        main.removeCallbacks(countdownTick);
    }

    /** When the card's countdown ends (elapsedRealtime ms) and its length, or {0, 0} without one. */
    long[] countdown() {
        return pendingConfirm == null || countdownEnd == 0
                ? new long[]{0, 0}
                : new long[]{countdownEnd, countdownLength};
    }

    private void showCard(Card card) {
        if (pendingConfirm != null) {
            queued.add(card);
            notifyChanged();
            return;
        }
        shownCard = card;
        endCountdown();
        cancelVoiceWait();
        pendingConfirm = card.cb;
        cardChat = card.chat == null || sessions == null ? null : sessions.find(card.chat);
        asking = card.options != null;
        askOptions = card.options;
        vibrate(60);
        if (card.countdown > 0) startCountdown(card.countdown);
        notifyChanged();
        noticeWaitingCard();
        speakCard(card);
    }

    private void speakCard(final Card card) {
        if (!Prefs.speakReplies(svc) || CodexLive.on()) return;
        String said = card.options == null
                ? svc.getString(R.string.voice_card_approval, card.text)
                : svc.getString(R.string.voice_card_question, card.text, android.text.TextUtils.join(", ", card.options));
        final boolean answer = Prefs.voiceCards(svc);
        if (answer && card.options == null) said += " " + svc.getString(R.string.voice_card_hint);
        Voice.speak(svc, said);
        if (!answer) return;
        final ConfirmCallback cb = card.cb;
        final long from = SystemClock.elapsedRealtime();
        cancelVoiceWait();
        voiceWait = new Runnable() {
            @Override
            public void run() {
                if (pendingConfirm != cb) return;
                long waited = SystemClock.elapsedRealtime() - from;
                if ((Voice.isSpeaking() || waited < 2500) && waited < 120_000) {
                    main.postDelayed(this, 300);
                    return;
                }
                listenForCard(card, 0);
            }
        };
        main.postDelayed(voiceWait, 1200);
    }

    private void listenForCard(final Card card, final int tries) {
        final ConfirmCallback cb = card.cb;
        if (pendingConfirm != cb || Triggers.locked(svc)) return;
        Voice.listen(svc, new Voice.Listener() {
            @Override
            public void onPartial(String text) {
            }

            @Override
            public void onFinal(String text) {
                if (pendingConfirm != cb || Triggers.locked(svc)) return;
                String heard = " " + text.toLowerCase(Ui.locale(svc))
                        .replaceAll("[\\p{Punct}¿¡。、，！？]+", " ").replaceAll("\\s+", " ").trim() + " ";
                if (card.options != null) {
                    for (String o : card.options) {
                        String opt = " " + o.toLowerCase(Ui.locale(svc))
                                .replaceAll("[\\p{Punct}]+", " ").replaceAll("\\s+", " ").trim() + " ";
                        if (opt.trim().length() > 0 && heard.contains(opt)) {
                            answerOption(o);
                            return;
                        }
                    }
                    answerOption(text.trim());
                    return;
                }
                boolean yes = heardOne(heard, R.string.voice_card_yes);
                boolean no = heardOne(heard, R.string.voice_card_no);
                if (yes != no) {
                    answerConfirm(yes);
                } else if (tries < 2) {
                    Voice.speak(svc, svc.getString(R.string.voice_card_hint));
                    cancelVoiceWait();
                    voiceWait = new Runnable() {
                        @Override
                        public void run() {
                            if (pendingConfirm != cb) return;
                            if (Voice.isSpeaking()) main.postDelayed(this, 300);
                            else listenForCard(card, tries + 1);
                        }
                    };
                    main.postDelayed(voiceWait, 1500);
                }
            }

            @Override
            public void onEnd(String message) {
            }
        });
    }

    private void cancelVoiceWait() {
        if (voiceWait != null) {
            main.removeCallbacks(voiceWait);
            voiceWait = null;
        }
    }

    private boolean heardOne(String heard, int list) {
        for (String w : svc.getString(list).split(",")) {
            String x = w.trim().toLowerCase(Ui.locale(svc));
            if (!x.isEmpty() && heard.contains(" " + x + " ")) return true;
        }
        return false;
    }

    private void showNext() {
        while (pendingConfirm == null && !queued.isEmpty()) {
            Card next = queued.poll();
            if (next.chat != null && (sessions == null || sessions.find(next.chat) == null)) {
                next.cb.onAnswer(false, null);
            } else {
                showCard(next);
            }
        }
    }

    /**
     * Every card waiting for the user, the shown one first: {chat id (null: another session), text, "ask" or "", the
     * paired computer that asks or null}.
     */
    List<String[]> openCards() {
        List<String[]> out = new ArrayList<>();
        if (pendingConfirm == null) return out;
        if (shownCard != null) {
            out.add(new String[]{shownCard.chat, shownCard.text, shownCard.options != null ? "ask" : "", shownCard.from});
        }
        for (Card c : queued) {
            out.add(new String[]{c.chat, c.text, c.options != null ? "ask" : "", c.from});
        }
        return out;
    }

    /** A card waits for the user in this chat (shown or queued). */
    boolean waitingIn(Sessions.Session s) {
        if (pendingConfirm == null || s == null) return false;
        if (shownCard != null && s.id.equals(shownCard.chat)) return true;
        for (Card c : queued) if (s.id.equals(c.chat)) return true;
        return false;
    }

    void bringForward(String chat, String text) {
        if (pendingConfirm == null || shownCard == null || countdownEnd != 0) return;
        if (Objects.equals(chat, shownCard.chat) && text.equals(shownCard.text)) return;
        Card next = null;
        for (Card c : queued) {
            if (Objects.equals(chat, c.chat) && text.equals(c.text)) {
                next = c;
                break;
            }
        }
        if (next == null) return;
        queued.remove(next);
        queued.addFirst(shownCard);
        pendingConfirm = null;
        shownCard = null;
        cardChat = null;
        asking = false;
        askOptions = null;
        cancelVoiceWait();
        showCard(next);
    }

    int cardCount() {
        return pendingConfirm == null ? 0 : queued.size() + 1;
    }

    boolean confirming() {
        return pendingConfirm != null;
    }

    boolean expanded() {
        return false;
    }

    void cancelConfirm(ConfirmCallback cb) {
        if (pendingConfirm != cb) {
            queued.removeIf(c -> c.cb == cb);
            notifyChanged();
            return;
        }
        clearCurrent();
        notifyChanged();
        showNext();
    }

    private void autoApprove() {
        ConfirmCallback cb = pendingConfirm;
        Sessions.Session chat = cardChat;
        String text = shownCard == null ? "" : shownCard.text;
        clearCurrent();
        if (chat != null && hub != null && !"opencode".equals(chat.backend)) {
            hub.note(chat, Kind.STEP, svc.getString(R.string.card_note_auto_approved, text.trim()));
        }
        if (cb != null) cb.onAutoApproved();
        notifyChanged();
        showNext();
    }

    private void answerChange(String change) {
        ConfirmCallback cb = pendingConfirm;
        Sessions.Session chat = cardChat;
        boolean wasAsking = asking;
        clearCurrent();
        if (chat != null && hub != null && !"opencode".equals(chat.backend)) {
            hub.note(chat, Kind.STEP, svc.getString(
                    wasAsking ? R.string.card_note_answered : R.string.card_note_change_requested,
                    clip(change, 80)));
        }
        if (cb != null) cb.onAnswer(false, change);
        notifyChanged();
        showNext();
    }

    private void answerOption(String option) {
        ConfirmCallback cb = pendingConfirm;
        Sessions.Session chat = cardChat;
        clearCurrent();
        if (chat != null && hub != null && !"opencode".equals(chat.backend)) {
            hub.note(chat, Kind.STEP, svc.getString(R.string.card_note_answered, clip(option, 80)));
        }
        if (cb != null) cb.onAnswer(true, option);
        notifyChanged();
        showNext();
    }

    private void answerConfirm(boolean approved) {
        ConfirmCallback cb = pendingConfirm;
        Sessions.Session chat = cardChat;
        boolean wasAsking = asking;
        String text = shownCard == null ? "" : shownCard.text;
        clearCurrent();
        if (chat != null && hub != null && !"opencode".equals(chat.backend)) {
            hub.note(chat, Kind.STEP, wasAsking ? svc.getString(R.string.card_note_skipped)
                    : approved ? svc.getString(R.string.card_note_approved, text.trim())
                    : svc.getString(R.string.card_note_denied));
        }
        if (cb != null) cb.onAnswer(approved, null);
        notifyChanged();
        showNext();
    }

    private void clearCurrent() {
        pendingConfirm = null;
        shownCard = null;
        cardChat = null;
        asking = false;
        askOptions = null;
        endCountdown();
        cancelVoiceWait();
    }

    void answerFromNotice(String chat, String text, boolean approved, String option) {
        if (pendingConfirm == null || shownCard == null || text == null) return;
        if (!Objects.equals(shownCard.chat, chat) || !shownCard.text.equals(text)) return;
        if (option != null) {
            if (asking && askOptions != null && askOptions.contains(option)) answerOption(option);
        } else if (!asking) {
            answerConfirm(approved);
        }
    }

    void noticeWaitingCard() {
        if (pendingConfirm == null || shownCard == null) return;
        Triggers.approvalShown(svc, shownCard.chat, shownCard.text, shownCard.countdown,
                !asking && shownCard.open, asking && shownCard.open ? askOptions : null, shownCard.from);
    }

    private void notifyChanged() {
        if (hub != null) hub.changed();
    }

    private void openChat(Sessions.Session ses) {
        if (hub != null) hub.select(ses);
        Intent i = new Intent(svc, ChatActivity.class)
                .putExtra("id", ses.id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        svc.startActivity(i);
    }

    private void openMain() {
        svc.startActivity(new Intent(svc, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    private void vibrate(long ms) {
        try {
            Vibrator v = svc.getSystemService(Vibrator.class);
            if (v != null && v.hasVibrator()) {
                v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE));
            }
        } catch (RuntimeException ignored) {
        }
    }

    private static String clip(String s, int max) {
        if (s == null) return "";
        String t = s.trim();
        return t.length() <= max ? t : t.substring(0, max - 1) + "\u2026";
    }
}
