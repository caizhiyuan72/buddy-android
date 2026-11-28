package app.buddy.assistant;

import android.app.Dialog;
import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.widget.Button;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static app.buddy.assistant.Ui.*;

/** Home screen: the list of chats. */
public class MainActivity extends Screen implements ChatHub.Listener, Account.Listener {
    private ChatHub hub;
    private LinearLayout list;
    /** The archived chats are shown instead of the others (see setArchivedView). */
    private boolean showArchived;
    private FrameLayout navSlot;

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent.getBooleanExtra("update", false)) Updates.showSheet(this);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        hub = ChatHub.get(this);
        if (!Prefs.onboarded(this)) {
            // already set up: no need for the guide
            if (new SetupState(this).count() >= 3) Prefs.setOnboarded(this, true);
            else startActivity(new Intent(this, OnboardingActivity.class));
        }
        // Needed for the "Buddy is hidden" notification after dragging the bubble away.
        // from the "update available" notification
        if (state == null && getIntent().getBooleanExtra("update", false)) Updates.showSheet(this);
        if (getIntent().getBooleanExtra("askMic", false) && !Voice.micAllowed(this)) {
            Voice.askMic(this, 3);
        } else if (android.os.Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 2);
        }
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(BG);
        root.setFitsSystemWindows(true);
        LinearLayout column = column(this);
        ScrollView scroll = new ScrollView(this);
        list = column(this);
        list.setPaddingRelative(0, dp(this, 8), 0, dp(this, 88));
        scroll.addView(list);
        column.addView(scroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        navSlot = new FrameLayout(this);
        column.addView(navSlot, full());
        root.addView(column);

        // "New chat" extended FAB above the nav
        LinearLayout fab = row(this);
        fab.setPaddingRelative(dp(this, 18), 0, dp(this, 22), 0);
        fab.setGravity(Gravity.CENTER_VERTICAL);
        fab.setBackground(outlined(this, ACCENT, 16, Theme.withAlpha(ON_ACCENT, 0x24), 1));
        fab.setForeground(getDrawable(ripple(this, false)));
        fab.setElevation(dp(this, 5));
        fab.addView(icon(this, R.drawable.ms_add, ON_ACCENT, 24));
        TextView ft = title(this, getString(R.string.main_new_chat), 15);
        ft.setTextColor(ON_ACCENT);
        ft.setPaddingRelative(dp(this, 8), 0, 0, 0);
        fab.addView(ft);
        fab.setOnClickListener(v -> newChatSheet(null));
        FrameLayout.LayoutParams fp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(this, 52),
                Gravity.BOTTOM | Gravity.END);
        fp.setMarginEnd(dp(this, 16));
        fp.bottomMargin = dp(this, 104); // above the floating nav
        root.addView(fab, fp);
        setContentView(root);
    }

    /** The chat list is in front: it lists the cards waiting, so the bubble needn't bring them up (issue #73). */
    static volatile boolean shown;

    @Override
    protected void onResume() {
        super.onResume();
        if (isFinishing()) return;
        shown = true;
        bubbleFollows();
        hub.addListener(this);
        Waiting.listener = waitingChanged;
        Providers.refresh(this); // fresh model lists before a picker opens (a local server's every time)
        render();
        Account.addListener(this);
        Account.CLAUDE.refreshIfStale(this);
        Account.CODEX.refreshIfStale(this);
        Account.OPENCODE.refreshIfStale(this);
        Account.AGY.refreshIfStale(this);
        Account.GROK.refreshIfStale(this);
        Account.COPILOT.refreshIfStale(this);
        Account.PI.refreshIfStale(this);
    }

    private final Runnable waitingChanged = this::render;

    private static void bubbleFollows() {
        BuddyService svc = BuddyService.get();
        if (svc != null && svc.bubble() != null) svc.bubble().applyEnabled();
    }

    @Override
    public void onAccountChanged() {
        if (!isFinishing() && !isDestroyed()) render();
    }

    @Override
    protected void onPause() {
        shown = false;
        bubbleFollows();
        hub.removeListener(this);
        if (Waiting.listener == waitingChanged) Waiting.listener = null;
        Account.removeListener(this);
        super.onPause();
    }

    @Override
    public void onChatsChanged() {
        render();
    }

    @Override
    public void onMessage(Sessions.Session ses, Sessions.Msg msg) {
    }

    /**
     * Back from the archived chats to all of them, on Android 13+ where onBackPressed isn't called (an
     * OnBackInvokedCallback, made only there: the class doesn't exist before).
     */
    private Object archivedBack;

    private void setArchivedView(boolean on) {
        if (showArchived == on) return;
        archivedMode(on);
        render();
    }

    /** As setArchivedView, without drawing again (render itself may call it). */
    private void archivedMode(boolean on) {
        showArchived = on;
        if (android.os.Build.VERSION.SDK_INT < 33) return;
        if (archivedBack == null) archivedBack = (android.window.OnBackInvokedCallback) () -> setArchivedView(false);
        android.window.OnBackInvokedCallback cb = (android.window.OnBackInvokedCallback) archivedBack;
        if (on) getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb);
        else getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(cb);
    }

    @Override
    public void onBackPressed() { // Android 11 and 12
        if (showArchived) setArchivedView(false);
        else super.onBackPressed();
    }

    private void render() {
        list.removeAllViews();
        navSlot.removeAllViews();
        navSlot.addView(bottomNav(this, NAV_CHATS, hub.runningCount()));

        // header
        SetupState setup = new SetupState(this);
        boolean ready = setup.canRun();
        LinearLayout top = row(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPaddingRelative(dp(this, 16), dp(this, 12), dp(this, 16), 0);
        FrameLayout tile = new FrameLayout(this);
        tile.setBackground(outlined(this, ACCENT_SOFT, 12, Theme.withAlpha(ACCENT, 0x46), 1));
        ImageView face = new ImageView(this);
        Face.set(face, R.drawable.bubble_face);
        int fs = dp(this, Face.size(this, 26, 32));
        tile.addView(face, new FrameLayout.LayoutParams(fs, fs, Gravity.CENTER));
        top.addView(tile, new LinearLayout.LayoutParams(dp(this, 36), dp(this, 36)));
        LinearLayout name = column(this);
        name.setPaddingRelative(dp(this, 12), 0, 0, 0);
        LinearLayout brand = row(this);
        brand.setGravity(Gravity.CENTER_VERTICAL);
        brand.addView(single(title(this, "Buddy", 17)));
        TextView edition = badge("Studio", ACCENT_TEXT, ACCENT_SOFT, Theme.withAlpha(ACCENT, 0x46));
        LinearLayout.LayoutParams ep = wrap();
        ep.setMarginStart(dp(this, 8));
        brand.addView(edition, ep);
        name.addView(brand, full());
        top.addView(name, weight1());
        // archived chats: a view of their own, one tap from the top (it was a section at the very end of the list)
        final List<Sessions.Session> archived = new ArrayList<>(); // (a helper's chat is listed by its parent's)
        for (Sessions.Session ses : hub.sessions.all)
            if (ses.parent.isEmpty() && ses.archived && !ses.running && !ses.messages.isEmpty()) archived.add(ses);
        java.util.Collections.sort(archived, (a, b) -> Long.compare(b.updated, a.updated));
        int archivedCount = archived.size();
        if (archivedCount == 0 && showArchived) archivedMode(false); // the last one was taken out of the archive
        if (!showArchived) top.addView(headerButton(R.drawable.ms_create_new_folder, R.string.chat_folder_new,
                () -> editChatFolder(null)));
        if (archivedCount > 0 || showArchived) {
            top.addView(headerButton(showArchived ? R.drawable.ms_arrow_back : R.drawable.ms_archive,
                    showArchived ? R.string.main_archived_back : R.string.main_archived_open,
                    () -> setArchivedView(!showArchived)));
        }
        top.addView(headerButton(R.drawable.ms_search, R.string.search_title, () -> go(SearchActivity.class)));
        list.addView(top, full());
        if (!showArchived) {
            LinearLayout status = row(this);
            status.setGravity(Gravity.CENTER_VERTICAL);
            status.setMinimumHeight(dp(this, 32));
            status.addView(dot(this, ready ? OK : ACCENT, 7));
            TextView st = single(monoText(this, ready ? getString(R.string.main_status_ready, "127.0.0.1:" + McpServer.PORT)
                    : getString(R.string.main_status_setup, setup.count(), 5), 12, MUTED));
            st.setPaddingRelative(dp(this, 6), 0, dp(this, 8), 0);
            status.addView(st, weight1());
            if (SetupState.signedIn(this, "agy")) {
                LinearLayout quota = row(this);
                quota.setGravity(Gravity.CENTER_VERTICAL);
                quota.setMinimumHeight(dp(this, 44));
                quota.setPaddingRelative(dp(this, 8), 0, dp(this, 8), 0);
                quota.setBackground(outlined(this, CARD, 14, LINE, 1));
                quota.setForeground(getDrawable(ripple(this, false)));
                quota.addView(icon(this, R.drawable.ms_speed, ACCENT_TEXT, 16));
                TextView label = single(text(this, Account.AGY.name(), 12, ACCENT_TEXT));
                label.setPaddingRelative(dp(this, 6), 0, 0, 0);
                quota.addView(label);
                quota.setContentDescription(getString(R.string.agy_usage_title));
                quota.setOnClickListener(v -> AgyUsageUi.show(this, hub, null));
                status.addView(quota, wrap());
            }
            LinearLayout.LayoutParams hp = inset(this);
            hp.topMargin = dp(this, 6);
            list.addView(status, hp);
        }
        list.addView(largeTitle(this, getString(showArchived ? R.string.main_archived_title : R.string.ui_nav_chats)), full());
        if (showArchived) { // only the archived chats, newest first
            if (!archived.isEmpty()) list.addView(chatGroup(archived), inset(this));
            return;
        }

        if (!ready || setup.next() >= 0 && setup.next() < 3) {
            LinearLayout warn = row(this);
            warn.setPaddingRelative(dp(this, 16), dp(this, 14), dp(this, 12), dp(this, 14));
            warn.setBackground(rounded(this, ACCENT_SOFT, 20));
            warn.addView(icon(this, R.drawable.ms_build_circle, ACCENT_TEXT, 24));
            LinearLayout wt = column(this);
            wt.setPaddingRelative(dp(this, 12), 0, dp(this, 8), 0);
            wt.addView(title(this, getString(R.string.main_setup_title), 15));
            int n = setup.next();
            wt.addView(text(this, n >= 0 ? getString(R.string.main_setup_next, SetupState.step(n))
                    : getString(R.string.main_setup_next_accessibility), 13, MUTED));
            warn.addView(wt, weight1());
            warn.addView(icon(this, R.drawable.ms_chevron_right, MUTED, 22));
            warn.setOnClickListener(v -> go(SetupActivity.class));
            LinearLayout.LayoutParams wp = full();
            wp.leftMargin = wp.rightMargin = dp(this, 16);
            wp.topMargin = dp(this, 12);
            wp.bottomMargin = 0;
            list.addView(warn, wp);
        }

        List<Waiting.Item> waiting = Waiting.all(this);
        if (!waiting.isEmpty()) { // replies the rules wrote that wait for the user's OK
            List<String> names = new ArrayList<>();
            for (Waiting.Item it : waiting) if (!names.contains(it.who)) names.add(it.who);
            LinearLayout wb = row(this);
            wb.setGravity(Gravity.CENTER_VERTICAL);
            wb.setPaddingRelative(dp(this, 16), dp(this, 14), dp(this, 12), dp(this, 14));
            wb.setBackground(rounded(this, ACCENT_SOFT, 20));
            wb.addView(icon(this, R.drawable.ms_chat_bubble, ACCENT_TEXT, 24));
            LinearLayout wt = column(this);
            wt.setPaddingRelative(dp(this, 12), 0, dp(this, 8), 0);
            wt.addView(title(this, getString(R.string.waiting_title) + " · " + waiting.size(), 15));
            wt.addView(text(this, getString(R.string.waiting_banner_text, android.text.TextUtils.join(", ", names)), 13, MUTED));
            wb.addView(wt, weight1());
            wb.addView(icon(this, R.drawable.ms_chevron_right, MUTED, 22));
            wb.setOnClickListener(v -> go(WaitingActivity.class));
            LinearLayout.LayoutParams wp = full();
            wp.leftMargin = wp.rightMargin = dp(this, 16);
            wp.topMargin = dp(this, 12);
            wp.bottomMargin = 0;
            list.addView(wb, wp);
        }

        // approvals and questions waiting in the bubble, one row each: a tap opens the chat with its card
        Bubble bubble = BuddyService.get() == null ? null : BuddyService.get().bubble();
        List<String[]> cards = bubble == null ? new ArrayList<>() : bubble.openCards();
        if (!cards.isEmpty()) {
            list.addView(sectionHeader(getString(R.string.waiting_title), cards.size()));
            LinearLayout g = group(this);
            for (String[] c : cards) addToGroup(this, g, cardRow(c, bubble), 52); // a 24dp icon: text at 14+24+14
            list.addView(g, inset(this));
        }

        List<Sessions.Session> working = new ArrayList<>(), pinned = new ArrayList<>(), recent = new ArrayList<>();
        for (Sessions.Session ses : hub.sessions.all) {
            if (!ses.parent.isEmpty()) continue; // a helper: its parent's chat lists it
            if (workingOrWaiting(ses, bubble)) working.add(ses);
            else if (hub.sessions.chatFolder(ses.chatFolder) != null) continue;
            else if (ses.messages.isEmpty()) continue; // hide untouched new chats
            else if (ses.archived) continue; // in the archived list above
            else if (ses.pinned) pinned.add(ses);
            else recent.add(ses);
        }
        java.util.Collections.sort(pinned, (a, b) -> Long.compare(b.updated, a.updated));
        java.util.Collections.sort(recent, (a, b) -> Long.compare(b.updated, a.updated));
        if (bubble != null) working.sort((a, b) -> Boolean.compare(waitingIn(b, bubble), waitingIn(a, bubble)));
        if (!working.isEmpty()) {
            list.addView(sectionHeader(getString(R.string.main_section_working), working.size()));
            list.addView(chatGroup(working), inset(this));
        }
        renderChatFolders(working);
        if (!pinned.isEmpty()) {
            list.addView(sectionLabel(this, getString(R.string.main_section_pinned)));
            list.addView(chatGroup(pinned), inset(this));
        }
        if (!recent.isEmpty()) {
            list.addView(sectionLabel(this, getString(R.string.main_section_recent)));
            list.addView(chatGroup(recent), inset(this));
        }
        if (!archived.isEmpty()) { // one row at the end that opens them (as the archive button at the top does)
            LinearLayout head = listRow(this);
            head.setGravity(Gravity.CENTER_VERTICAL);
            head.setPaddingRelative(dp(this, 20), dp(this, 18), dp(this, 20), dp(this, 10));
            head.addView(text(this, getString(R.string.main_section_archived, archived.size()), 14, MUTED), weight1());
            head.addView(icon(this, R.drawable.ms_chevron_right, MUTED, 22));
            head.setOnClickListener(v -> setArchivedView(true));
            list.addView(head, full());
        }
        if (working.isEmpty() && pinned.isEmpty() && recent.isEmpty() && archived.isEmpty() && hub.sessions.folders.isEmpty()) {
            LinearLayout empty = column(this);
            empty.setGravity(Gravity.CENTER_HORIZONTAL);
            empty.setPaddingRelative(dp(this, 32), dp(this, 64), dp(this, 32), 0);
            empty.addView(icon(this, R.drawable.ms_forum, MUTED, 40));
            TextView et = title(this, getString(R.string.main_empty_title), 17);
            et.setPaddingRelative(0, dp(this, 12), 0, dp(this, 4));
            empty.addView(et);
            TextView es = text(this, getString(R.string.main_empty_text), 14, MUTED);
            es.setGravity(Gravity.CENTER);
            empty.addView(es);
            list.addView(empty, full());
        }
    }

    private View sectionHeader(String label, int count) {
        LinearLayout r = row(this);
        TextView l = sectionLabel(this, label);
        l.setPaddingRelative(dp(this, 20), dp(this, 20), dp(this, 8), dp(this, 8));
        r.addView(l);
        TextView n = text(this, String.valueOf(count), 12, ON_ACCENT);
        n.setTypeface(sans(this, 700));
        n.setGravity(Gravity.CENTER);
        n.setMinWidth(dp(this, 20));
        n.setPaddingRelative(dp(this, 6), dp(this, 1), dp(this, 6), dp(this, 1));
        n.setBackground(rounded(this, ACCENT, 10));
        LinearLayout.LayoutParams np = wrap();
        np.topMargin = dp(this, 12);
        n.setLayoutParams(np);
        r.addView(n);
        return r;
    }

    /** A card waiting in the bubble ({chat id, text, "ask" or ""}, see Bubble.openCards). */
    private View cardRow(String[] card, Bubble bubble) {
        Sessions.Session ses = card[0] == null ? null : hub.sessions.find(card[0]);
        LinearLayout r = listRow(this);
        r.setPaddingRelative(dp(this, 14), dp(this, 14), dp(this, 14), dp(this, 14));
        r.addView(icon(this, "ask".equals(card[2]) ? R.drawable.ms_chat_bubble : R.drawable.ms_shield_person, ACCENT, 24));
        LinearLayout col = column(this);
        col.setPaddingRelative(dp(this, 14), 0, 0, 0);
        col.addView(single(title(this, ses != null ? ses.label() : card.length > 3 && card[3] != null ? card[3]
                : getString(R.string.main_card_other_session), 15)));
        TextView t = text(this, card[1].replace('\n', ' '), 14, MUTED);
        t.setMaxLines(2);
        t.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(t);
        r.addView(col, weight1());
        r.addView(icon(this, R.drawable.ms_chevron_right, MUTED, 22));
        r.setOnClickListener(v -> {
            Bubble.Card selected = bubble.bringForward(card[0], card[1], card.length > 3 ? card[3] : null, "ask".equals(card[2]));
            if (ses != null) open(ses);
            else if (bubble.isShownOutside(selected)) showOutsideCard(bubble, selected);
        });
        return r;
    }

    /** In-app approval/question sheet for an outside session (no chat of its own, and no floating bubble). */
    private void showOutsideCard(Bubble bubble, Bubble.Card card) {
        if (!bubble.isShownOutside(card)) return;
        String ask = card.text;
        List<String> options = card.options;
        boolean asking = options != null;
        LinearLayout box = column(this);
        String heading = card.from != null ? card.from : getString(R.string.main_card_other_session);
        box.addView(title(this, heading, 18));
        TextView body = text(this, ask, 15, TEXT);
        body.setPaddingRelative(0, dp(this, 10), 0, dp(this, 14));
        box.addView(body);
        final Dialog[] holder = new Dialog[1];
        if (asking) {
            for (String o : options) {
                Button b = button(this, o, false);
                b.setBackground(outlined(this, CARD2, 12, Theme.withAlpha(ACCENT, 0x40), 1));
                b.setOnClickListener(v -> {
                    if (bubble.isShownOutside(card)) bubble.pickFromApp(o);
                    if (holder[0] != null) holder[0].dismiss();
                    render();
                });
                LinearLayout.LayoutParams bp = full();
                bp.bottomMargin = dp(this, 8);
                box.addView(b, bp);
            }
            android.widget.EditText own = new android.widget.EditText(this);
            own.setHint(R.string.chat_answer_hint);
            own.setHintTextColor(MUTED);
            own.setTextColor(TEXT);
            own.setTextSize(15);
            own.setBackground(outlined(this, BG, 12, OUTLINE, 1));
            own.setPaddingRelative(dp(this, 12), dp(this, 10), dp(this, 12), dp(this, 10));
            LinearLayout.LayoutParams op = full();
            op.topMargin = dp(this, 4);
            box.addView(own, op);
            LinearLayout btns = row(this);
            Button skip = button(this, getString(R.string.card_skip), false);
            skip.setOnClickListener(v -> {
                if (bubble.isShownOutside(card)) bubble.answerFromApp(false);
                if (holder[0] != null) holder[0].dismiss();
                render();
            });
            Button send = button(this, getString(R.string.chat_send), true);
            send.setOnClickListener(v -> {
                String t = own.getText().toString().trim();
                if (t.isEmpty()) return;
                if (bubble.isShownOutside(card)) bubble.changeFromApp(t);
                if (holder[0] != null) holder[0].dismiss();
                render();
            });
            LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, dp(this, 48), 1);
            lp1.setMarginEnd(dp(this, 8));
            btns.addView(skip, lp1);
            btns.addView(send, new LinearLayout.LayoutParams(0, dp(this, 48), 1));
            LinearLayout.LayoutParams rlp = full();
            rlp.topMargin = dp(this, 12);
            box.addView(btns, rlp);
        } else {
            LinearLayout btns = row(this);
            Button deny = button(this, getString(R.string.card_deny), false);
            deny.setTextColor(ERR);
            deny.setBackground(rounded(this, ERR_SOFT, 14));
            deny.setOnClickListener(v -> {
                if (bubble.isShownOutside(card)) bubble.answerFromApp(false);
                if (holder[0] != null) holder[0].dismiss();
                render();
            });
            Button approve = button(this, getString(R.string.card_approve), true);
            approve.setOnClickListener(v -> {
                if (bubble.isShownOutside(card)) bubble.answerFromApp(true);
                if (holder[0] != null) holder[0].dismiss();
                render();
            });
            LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, dp(this, 48), 1);
            lp1.setMarginEnd(dp(this, 8));
            btns.addView(deny, lp1);
            btns.addView(approve, new LinearLayout.LayoutParams(0, dp(this, 48), 1));
            box.addView(btns, full());
        }
        holder[0] = bottomSheet(this, box);
        holder[0].show();
    }

    /** Chats in one rounded card, a hairline between them. */
    private LinearLayout chatGroup(List<Sessions.Session> chats) {
        LinearLayout g = chatCard();
        for (Sessions.Session s : chats) addToGroup(this, g, chatRow(s), 50);
        return g;
    }

    private LinearLayout chatCard() {
        LinearLayout card = group(this);
        card.setBackground(outlined(this, CARD, 18, LINE, 1));
        card.setPadding(dp(this, 1), dp(this, 1), dp(this, 1), dp(this, 1));
        return card;
    }

    private TextView badge(String label, int ink, int fill, int stroke) {
        TextView badge = single(monoText(this, label, 11, ink));
        badge.setGravity(Gravity.CENTER);
        badge.setPaddingRelative(dp(this, 7), dp(this, 3), dp(this, 7), dp(this, 3));
        badge.setBackground(outlined(this, fill, 10, stroke, 1));
        return badge;
    }

    private View headerButton(int icon, int label, Runnable tap) {
        android.widget.ImageButton button = iconButton(this, icon, getString(label), ACCENT_TEXT);
        button.setBackground(outlined(this, CARD, 12, LINE, 1));
        button.setForeground(getDrawable(ripple(this, false)));
        button.setOnClickListener(v -> tap.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(this, 44), dp(this, 44));
        lp.setMarginStart(dp(this, 4));
        button.setLayoutParams(lp);
        return button;
    }

    private final java.util.Set<String> expandedFolders = new java.util.HashSet<>();

    private boolean waitingIn(Sessions.Session s, Bubble bubble) {
        if (bubble == null) return false;
        if (bubble.waitingIn(s)) return true;
        if (s.team != null) for (Sessions.Session member : Team.all(hub, s.id)) {
            if (bubble.waitingIn(member)) return true;
        }
        return false;
    }

    private boolean workingOrWaiting(Sessions.Session s, Bubble bubble) {
        return Team.working(hub, s) || waitingIn(s, bubble);
    }

    private void renderChatFolders(List<Sessions.Session> working) {
        for (Sessions.ChatFolder f : hub.sessions.folders) {
            LinearLayout folders = chatCard();
            List<Sessions.Session> chats = new ArrayList<>();
            boolean active = false, unread = false;
            for (Sessions.Session s : hub.sessions.all) {
                if (!s.parent.isEmpty() || !f.id.equals(s.chatFolder) || (!s.running && s.messages.isEmpty())) continue;
                boolean workingHere = working.contains(s);
                if (s.archived && !workingHere) continue;
                chats.add(s);
                active |= workingHere;
                unread |= s.unread;
            }
            chats.sort(java.util.Comparator.comparing((Sessions.Session s) -> !s.running)
                    .thenComparing(s -> !s.pinned).thenComparing((a, b) -> Long.compare(b.updated, a.updated)));
            boolean expanded = expandedFolders.contains(f.id);
            LinearLayout line = listRow(this);
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setPaddingRelative(dp(this, 12), 0, dp(this, 4), 0);
            LinearLayout toggle = row(this);
            toggle.setGravity(Gravity.CENTER_VERTICAL);
            toggle.setMinimumHeight(dp(this, 48));
            FrameLayout folderIcon = new FrameLayout(this);
            folderIcon.setBackground(outlined(this, ACCENT_SOFT, 10, Theme.withAlpha(ACCENT, 0x40), 1));
            folderIcon.addView(icon(this, R.drawable.ms_folder, ACCENT_TEXT, 17),
                    new FrameLayout.LayoutParams(dp(this, 17), dp(this, 17), Gravity.CENTER));
            toggle.addView(folderIcon, new LinearLayout.LayoutParams(dp(this, 30), dp(this, 30)));
            LinearLayout labels = column(this);
            labels.setPaddingRelative(dp(this, 8), dp(this, 6), dp(this, 8), dp(this, 6));
            labels.addView(single(title(this, f.name, 15)), full());
            if (!f.project.isEmpty()) {
                LinearLayout project = row(this);
                project.setGravity(Gravity.CENTER_VERTICAL);
                project.setBackground(outlined(this, CARD2, 9, LINE, 1));
                project.setPaddingRelative(dp(this, 6), dp(this, 2), dp(this, 6), dp(this, 2));
                project.addView(icon(this, R.drawable.ms_folder, MUTED, 12));
                TextView projectName = single(text(this, f.project, 11, TEXT2));
                projectName.setPaddingRelative(dp(this, 4), 0, 0, 0);
                project.addView(projectName, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 1));
                project.setContentDescription(getString(R.string.chat_project) + " · " + f.project);
                LinearLayout.LayoutParams pp = wrap();
                pp.topMargin = dp(this, 3);
                labels.addView(project, pp);
            }
            toggle.addView(labels, weight1());
            if (active) {
                View state = icon(this, R.drawable.ms_schedule, ACCENT_TEXT, 16);
                state.setContentDescription(getString(R.string.main_chat_working));
                LinearLayout.LayoutParams stateParams = new LinearLayout.LayoutParams(dp(this, 16), dp(this, 16));
                stateParams.setMarginEnd(dp(this, 8));
                toggle.addView(state, stateParams);
            }
            if (unread) {
                View marker = dot(this, ACCENT, 8);
                marker.setContentDescription(getString(R.string.chat_folder_unread));
                ((LinearLayout.LayoutParams) marker.getLayoutParams()).setMarginEnd(dp(this, 8));
                toggle.addView(marker);
            }
            toggle.addView(badge(String.format(Ui.locale(this), "%d", chats.size()), TEXT2, CARD2, LINE));
            ImageView arrow = icon(this, expanded ? R.drawable.ms_expand_less : R.drawable.ms_expand_more, MUTED, 16);
            LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(dp(this, 16), dp(this, 16));
            ap.setMarginStart(dp(this, 4));
            toggle.addView(arrow, ap);
            toggle.setSelected(expanded);
            toggle.setOnClickListener(v -> {
                if (!expandedFolders.remove(f.id)) expandedFolders.add(f.id);
                render();
            });
            line.addView(toggle, weight1());
            android.widget.ImageButton more = iconButton(this, R.drawable.ms_more_vert, getString(R.string.chat_folder_edit), MUTED);
            more.setOnClickListener(v -> folderMenu(f));
            line.addView(more, new LinearLayout.LayoutParams(dp(this, 48), dp(this, 48)));
            addToGroup(this, folders, line, 12);
            if (expanded) {
                addToGroup(this, folders, folderAction(getString(R.string.main_new_chat), () -> newChatSheet(f)), 12);
                for (Sessions.Session s : chats) addToGroup(this, folders, chatRow(s), 50);
            }
            LinearLayout.LayoutParams fp = inset(this);
            fp.topMargin = dp(this, 8);
            list.addView(folders, fp);
        }
    }

    private View folderAction(String label, Runnable tap) {
        View action = menuRow(label, ACCENT_TEXT, tap);
        action.setPaddingRelative(dp(this, 12), dp(this, 12), dp(this, 12), dp(this, 12));
        action.setMinimumHeight(dp(this, 48));
        return action;
    }

    private void folderMenu(Sessions.ChatFolder folder) {
        LinearLayout c = column(this);
        c.addView(title(this, folder.name, 18));
        Dialog d = bottomSheet(this, c);
        c.addView(menuRow(getString(R.string.main_new_chat), TEXT, () -> {
            d.dismiss();
            expandedFolders.add(folder.id);
            newChatSheet(folder);
        }), full());
        c.addView(menuRow(getString(R.string.chat_folder_edit), TEXT, () -> {
            d.dismiss();
            editChatFolder(folder);
        }), full());
        c.addView(menuRow(getString(R.string.main_delete_action), ERR, () -> {
            d.dismiss();
            confirmSheet(this, getString(R.string.chat_folder_delete), getString(R.string.chat_folder_delete_info),
                    getString(R.string.main_delete_action), true, () -> {
                        expandedFolders.remove(folder.id);
                        hub.deleteChatFolder(folder);
                    });
        }), full());
        d.show();
    }

    private void editChatFolder(Sessions.ChatFolder folder) {
        LinearLayout c = protect(column(this));
        c.addView(title(this, getString(folder == null ? R.string.chat_folder_new : R.string.chat_folder_edit), 18));
        android.widget.EditText name = new android.widget.EditText(this);
        name.setSingleLine();
        name.setHint(R.string.chat_folder_name);
        name.setHintTextColor(MUTED);
        name.setTextColor(TEXT);
        name.setTextSize(15);
        name.setPaddingRelative(dp(this, 12), dp(this, 12), dp(this, 12), dp(this, 12));
        name.setBackground(outlined(this, BG, 12, OUTLINE, 1));
        if (folder != null) name.setText(folder.name);
        LinearLayout.LayoutParams np = full();
        np.topMargin = dp(this, 12);
        c.addView(name, np);
        String[] project = {folder == null ? "" : folder.project};
        Button pick = button(this, project[0].isEmpty() ? getString(R.string.chat_folder_no_project) : project[0], false);
        c.addView(sectionLabel(this, getString(R.string.chat_project)));
        c.addView(pick, full());
        pick.setOnClickListener(v -> chooseFolderProject(project[0], selected -> {
            project[0] = selected;
            pick.setText(selected.isEmpty() ? getString(R.string.chat_folder_no_project) : selected);
        }));
        Button save = button(this, getString(R.string.team_save), true);
        LinearLayout.LayoutParams sp = full();
        sp.height = dp(this, 52);
        sp.topMargin = dp(this, 14);
        c.addView(save, sp);
        Dialog d = bottomSheet(this, c);
        save.setOnClickListener(v -> {
            String value = name.getText().toString().trim();
            if (value.isEmpty()) {
                name.setError(getString(R.string.chat_folder_name));
                return;
            }
            String selected = project[0];
            if (!selected.isEmpty() && !FilePlaces.validProject(selected)) {
                android.widget.Toast.makeText(this, R.string.files_outside, android.widget.Toast.LENGTH_LONG).show();
                return;
            }
            Runnable apply = () -> {
                Sessions.ChatFolder saved = hub.saveChatFolder(folder, value, selected);
                expandedFolders.add(saved.id);
                d.dismiss();
                render();
            };
            boolean hasChats = folder != null && hub.sessions.all.stream().anyMatch(s -> folder.id.equals(s.chatFolder));
            if (hasChats && !selected.equals(folder.project)) {
                confirmSheet(this, getString(R.string.chat_folder_edit), getString(R.string.chat_folder_project_future),
                        getString(R.string.team_save), false, apply);
            } else apply.run();
        });
        d.show();
    }

    private void chooseFolderProject(String current, java.util.function.Consumer<String> select) {
        LinearLayout c = column(this);
        c.addView(title(this, getString(R.string.chat_project), 18));
        Dialog d = bottomSheet(this, c);
        View none = menuRow(getString(R.string.chat_folder_no_project), current.isEmpty() ? ACCENT_TEXT : TEXT, () -> {
            d.dismiss();
            select.accept("");
        });
        none.setSelected(current.isEmpty());
        c.addView(none, full());
        c.addView(menuRow(getString(R.string.chat_folder_new_project), ACCENT_TEXT, () -> {
            d.dismiss();
            ChatActivity.newProject(this, select);
        }), full());
        c.addView(sectionLabel(this, getString(R.string.chat_folder_existing_project)));
        d.show();
        new Thread(() -> {
            List<String> projects = FilePlaces.projectNames(this);
            if (!current.isEmpty() && !projects.contains(current)) projects.add(0, current);
            runOnUiThread(() -> {
                if (!d.isShowing()) return;
                if (projects.isEmpty()) {
                    c.addView(text(this, getString(R.string.chat_folder_no_projects), 13, MUTED), full());
                }
                for (String n : projects) {
                    boolean selected = n.equals(current);
                    View project = menuRow(n, selected ? ACCENT_TEXT : TEXT, () -> {
                        d.dismiss();
                        select.accept(n);
                    });
                    project.setSelected(selected);
                    c.addView(project, full());
                }
            });
        }, "chat-folder-projects").start();
    }

    private void moveChatSheet(Sessions.Session ses) {
        LinearLayout c = column(this);
        c.addView(title(this, getString(R.string.chat_folder_move), 18));
        Dialog d = bottomSheet(this, c);
        c.addView(menuRow(getString(R.string.chat_folder_none), TEXT, () -> {
            d.dismiss();
            hub.moveToChatFolder(ses, null, null);
        }), full());
        for (Sessions.ChatFolder f : hub.sessions.folders) {
            if (f.id.equals(ses.chatFolder)) continue;
            c.addView(menuRow(f.project.isEmpty() ? f.name : f.name + " · " + f.project, TEXT, () -> {
                d.dismiss();
                String project = f.project;
                boolean switchProject = !project.isEmpty() && !project.equals(ses.folder);
                java.util.function.Consumer<String> move = approvedProject -> {
                    expandedFolders.add(f.id);
                    if (!hub.moveToChatFolder(ses, f, approvedProject)) {
                        android.widget.Toast.makeText(this, R.string.chat_folder_moved_project_unchanged,
                                android.widget.Toast.LENGTH_LONG).show();
                    }
                };
                if (switchProject && !ses.messages.isEmpty() && !Team.working(hub, ses)) {
                    confirmSheet(this, getString(R.string.files_project_title, project), getString(R.string.files_project_text),
                            getString(R.string.chat_folder_move), false, () -> move.accept(project));
                } else move.accept(null);
            }), full());
        }
        d.show();
    }

    private View chatRow(final Sessions.Session ses) {
        LinearLayout r = listRow(this);
        r.setPaddingRelative(dp(this, 12), dp(this, 5), dp(this, 12), dp(this, 5));
        r.setMinimumHeight(dp(this, 48));
        r.setGravity(Gravity.CENTER_VERTICAL);
        TextView tile = agentTile(this, ses.backend);
        tile.setTextSize(11);
        tile.setIncludeFontPadding(false);
        int ink = agentColor(ses.backend);
        tile.setBackground(outlined(this, Theme.blend(ink, CARD, DARK ? 0.15f : 0.09f),
                9, Theme.blend(ink, CARD, DARK ? 0.29f : 0.19f), 1));
        r.addView(tile, new LinearLayout.LayoutParams(dp(this, 28), dp(this, 28)));
        LinearLayout col = column(this);
        col.setPaddingRelative(dp(this, 10), 0, 0, 0);

        LinearLayout first = row(this);
        first.setGravity(Gravity.CENTER_VERTICAL);
        first.addView(single(title(this, ses.label(), 15)), weight1());
        if (ses.pinned && !ses.archived) {
            android.widget.ImageView pin = icon(this, R.drawable.ms_push_pin, MUTED, 14);
            pin.setContentDescription(getString(R.string.chat_pinned_marker));
            LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(dp(this, 14), dp(this, 14));
            pp.setMarginStart(dp(this, 8));
            first.addView(pin, pp);
        }
        if (ses.schedule != null) { // a scheduled task
            android.widget.ImageView clock = icon(this, R.drawable.ms_schedule, MUTED, 14);
            clock.setContentDescription(getString(R.string.schedule_marker));
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(dp(this, 14), dp(this, 14));
            cp.setMarginStart(dp(this, 8));
            first.addView(clock, cp);
        }
        TextView time = monoText(this, ago(ses.updated), 12, MUTED);
        time.setPaddingRelative(dp(this, 8), 0, 0, 0);
        first.addView(time);
        if (ses.unread) {
            View d = dot(this, ACCENT, 8);
            ((LinearLayout.LayoutParams) d.getLayoutParams()).setMarginStart(dp(this, 6));
            first.addView(d);
        }
        col.addView(first, full());

        TextView meta = single(text(this, "", 12, MUTED));
        android.text.SpannableStringBuilder mb = new android.text.SpannableStringBuilder(Account.nameOf(ses.backend) + " · ");
        int ms = mb.length();
        mb.append(Models.shownModel(ses).toLowerCase(Ui.locale(this)));
        mb.setSpan(new android.text.style.TypefaceSpan(mono(this, 400)), ms, mb.length(), 0);
        meta.setText(mb);
        col.addView(meta);
        Bubble b = BuddyService.get() == null ? null : BuddyService.get().bubble();
        if (workingOrWaiting(ses, b)) {
            TextView s = single(monoText(this, waitingIn(ses, b) ? getString(R.string.main_chat_waiting)
                    : ses.status.isEmpty() ? getString(R.string.main_chat_working) : ses.status, 12, ACCENT_TEXT));
            s.setPaddingRelative(0, 0, 0, dp(this, 2));
            col.addView(s);
            col.addView(thinBar(this));
        }
        r.addView(col, weight1());
        r.setOnClickListener(v -> open(ses));
        r.setOnLongClickListener(v -> {
            chatMenu(ses);
            return true;
        });
        return r;
    }

    /** A long press on a chat: rename, pin, archive or delete it. */
    private void chatMenu(Sessions.Session ses) {
        LinearLayout c = column(this);
        TextView h = single(title(this, ses.label(), 18));
        h.setPaddingRelative(0, 0, 0, dp(this, 8));
        c.addView(h);
        final Dialog[] d = new Dialog[1];
        c.addView(menuRow(getString(R.string.chat_menu_rename), TEXT, () -> {
            d[0].dismiss();
            renameSheet(ses);
        }), full());
        if (!hub.sessions.folders.isEmpty()) c.addView(menuRow(getString(R.string.chat_folder_move), TEXT, () -> {
            d[0].dismiss();
            moveChatSheet(ses);
        }), full());
        if (!ses.archived) c.addView(menuRow(getString(ses.pinned ? R.string.chat_menu_unpin : R.string.chat_menu_pin), TEXT, () -> {
            d[0].dismiss();
            hub.setPinned(ses, !ses.pinned);
        }), full());
        c.addView(menuRow(getString(ses.archived ? R.string.chat_menu_unarchive : R.string.chat_menu_archive), TEXT, () -> {
            d[0].dismiss();
            hub.setArchived(ses, !ses.archived);
            if (ses.archived) android.widget.Toast.makeText(this, ses.schedule != null || !ses.later.isEmpty()
                    ? R.string.chat_archived_scheduled : R.string.chat_archived, android.widget.Toast.LENGTH_SHORT).show();
        }), full());
        c.addView(menuRow(getString(R.string.main_delete_action), ERR, () -> {
            d[0].dismiss();
            confirmSheet(this, getString(R.string.main_delete_title), ses.label(), getString(R.string.main_delete_action), true,
                    () -> hub.delete(ses));
        }), full());
        d[0] = bottomSheet(this, c);
        d[0].show();
    }

    private View menuRow(String label, int color, Runnable onTap) {
        LinearLayout r = listRow(this);
        r.setPaddingRelative(dp(this, 4), dp(this, 14), dp(this, 4), dp(this, 14));
        r.addView(text(this, label, 16, color), weight1());
        r.setOnClickListener(v -> onTap.run());
        return r;
    }

    /** The chat's name: empty goes back to its first message. */
    private void renameSheet(Sessions.Session ses) {
        LinearLayout c = column(this);
        c.addView(title(this, getString(R.string.chat_rename_title), 18));
        android.widget.EditText name = new android.widget.EditText(this);
        name.setText(ses.title);
        name.setSelectAllOnFocus(true);
        name.setHint(R.string.chat_rename_hint);
        name.setHintTextColor(MUTED);
        name.setTextColor(TEXT);
        name.setTextSize(15);
        name.setSingleLine(true);
        name.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        name.setPaddingRelative(dp(this, 12), dp(this, 12), dp(this, 12), dp(this, 12));
        name.setBackground(outlined(this, BG, 12, OUTLINE, 1));
        LinearLayout.LayoutParams np = full();
        np.topMargin = dp(this, 12);
        c.addView(name, np);
        android.widget.Button save = button(this, getString(R.string.chat_rename_save), true);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(this, 52));
        sp.topMargin = dp(this, 14);
        c.addView(save, sp);
        Dialog d = bottomSheet(this, c);
        save.setOnClickListener(v -> {
            hub.rename(ses, name.getText().toString());
            d.dismiss();
        });
        name.setOnEditorActionListener((v, id, ev) -> {
            save.performClick();
            return true;
        });
        android.view.Window w = d.getWindow();
        if (w != null) w.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                | android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        d.show();
        name.requestFocus();
    }

    private void newChatSheet(Sessions.ChatFolder folder) {
        LinearLayout c = column(this);
        TextView h = title(this, getString(R.string.main_new_chat), 18);
        h.setPaddingRelative(0, 0, 0, dp(this, 8));
        c.addView(h);
        final Dialog[] d = new Dialog[1];
        boolean linked = folder != null && !folder.project.isEmpty();
        if (folder != null) {
            c.addView(text(this, getString(R.string.chat_folder_name) + " · " + folder.name, 13, TEXT2), full());
            c.addView(text(this, getString(R.string.chat_project) + " · " + (linked
                    ? folder.project : getString(R.string.chat_folder_no_project)), 13, MUTED), full());
        }
        final boolean[] dev = {Prefs.devMode(this) || (linked && Linux.installed(this))};
        LinearLayout sw = protect(switchRow(this, getString(R.string.chat_linux_tools),
                getString(R.string.chat_linux_tools_info), dev[0], on -> dev[0] = on));
        sw.setPaddingRelative(dp(this, 4), dp(this, 4), dp(this, 4), dp(this, 12));
        c.addView(sw, full());
        String def = Prefs.backend(this);
        for (Account acc : Account.ALL) {
            String[] a = {acc.agent, acc.name(), acc.tagline()};
            // agents that aren't set up are greyed out; tapping one opens its setup instead of a chat
            boolean ready = SetupState.signedIn(this, acc.agent);
            if (!ready) a[2] = getString(SetupState.installed(this, acc.agent) ? R.string.main_new_chat_not_signed_in
                    : R.string.main_new_chat_not_installed);
            LinearLayout r = row(this);
            r.setPaddingRelative(dp(this, 4), dp(this, 12), dp(this, 4), dp(this, 12));
            r.setBackgroundResource(ripple(this, false));
            if (!ready) r.setAlpha(0.45f);
            r.addView(agentTile(this, a[0]));
            LinearLayout t = column(this);
            t.setPaddingRelative(dp(this, 14), 0, 0, 0);
            LinearLayout tr = row(this);
            tr.addView(title(this, a[1], 15));
            if (a[0].equals(def)) {
                TextView tag = monoText(this, getString(R.string.main_new_chat_default), 11, ACCENT_TEXT);
                tag.setPaddingRelative(dp(this, 6), dp(this, 1), dp(this, 6), dp(this, 1));
                tag.setBackground(rounded(this, ACCENT_SOFT, 6));
                LinearLayout.LayoutParams tp = wrap();
                tp.setMarginStart(dp(this, 8));
                tr.addView(tag, tp);
            }
            if (acc.freeTier()) {
                LinearLayout.LayoutParams tp = wrap();
                tp.setMarginStart(dp(this, 8));
                tr.addView(freeTag(this), tp);
            }
            t.addView(tr);
            t.addView(text(this, a[2], 13, MUTED));
            r.addView(t, weight1());
            r.addView(icon(this, R.drawable.ms_chevron_right, MUTED, 22));
            r.setOnClickListener(v -> {
                d[0].dismiss();
                if (ready) open(hub.create(a[0], true, dev[0], folder));
                else startActivity(new Intent(this, SignInActivity.class).putExtra("agent", a[0]));
            });
            c.addView(r, full());
        }
        d[0] = bottomSheet(this, c);
        d[0].show();
    }

    static String ago(long t) {
        long s = Math.max(0, (System.currentTimeMillis() - t) / 1000);
        if (s < 60) return BuddyApp.str(R.string.main_ago_now);
        if (s < 3600) return BuddyApp.plural(R.plurals.main_ago_minutes, (int) (s / 60), s / 60);
        if (s < 86400) return BuddyApp.plural(R.plurals.main_ago_hours, (int) (s / 3600), s / 3600);
        return BuddyApp.plural(R.plurals.main_ago_days, (int) (s / 86400), s / 86400);
    }

    private void go(Class<?> c) {
        startActivity(new Intent(this, c));
    }

    private void open(Sessions.Session ses) {
        hub.select(ses);
        startActivity(new Intent(this, ChatActivity.class).putExtra("id", ses.id));
    }
}
