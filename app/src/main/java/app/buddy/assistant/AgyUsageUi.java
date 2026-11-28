package app.buddy.assistant;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.NumberFormat;
import java.util.List;

import static app.buddy.assistant.Ui.*;

/** Quota details shared by the home screen, chat gauge and Antigravity account screen. */
final class AgyUsageUi {
    private AgyUsageUi() {
    }

    static void show(Activity a, ChatHub hub, Runnable updated) {
        LinearLayout sheet = column(a);
        sheet.addView(title(a, a.getString(R.string.agy_usage_title), 20), full());
        LinearLayout details = column(a);
        sheet.addView(details, full());
        TextView status = text(a, "", 13, MUTED);
        status.setVisibility(View.GONE);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        sheet.addView(status, full());
        Button refresh = button(a, a.getString(R.string.agy_usage_refresh), false);
        refresh.setTextColor(ACCENT_TEXT);
        refresh.setBackground(outlined(a, ACCENT_SOFT, 14, OUTLINE, 1));
        refresh.setForeground(a.getDrawable(ripple(a, false)));
        Drawable refreshIcon = a.getDrawable(R.drawable.ms_replay).mutate();
        refreshIcon.setTint(ACCENT_TEXT);
        refreshIcon.setBounds(0, 0, dp(a, 18), dp(a, 18));
        refresh.setCompoundDrawablesRelative(refreshIcon, null, null, null);
        refresh.setCompoundDrawablePadding(dp(a, 8));
        LinearLayout.LayoutParams bp = full();
        bp.topMargin = dp(a, 12);
        sheet.addView(refresh, bp);
        Dialog d = bottomSheet(a, sheet);
        Runnable render = () -> {
            details.removeAllViews();
            List<Usage.Group> groups = Usage.agyGroups(a);
            for (Usage.Group group : groups) {
                LinearLayout.LayoutParams cardParams = full();
                cardParams.topMargin = dp(a, 10);
                details.addView(groupCard(a, group), cardParams);
            }
            long at = Usage.agyUpdatedAt(a);
            if (!groups.isEmpty() && at > 0) {
                TextView time = text(a, a.getString(R.string.agy_usage_updated, Usage.timestamp(a, at)), 13, MUTED);
                time.setPaddingRelative(0, dp(a, 14), 0, 0);
                details.addView(time, full());
            }
        };
        refresh.setOnClickListener(v -> {
            refresh.setEnabled(false);
            refresh.setAlpha(0.6f);
            status.setText(R.string.agy_usage_loading);
            status.setVisibility(View.VISIBLE);
            hub.refreshAgyUsage(ok -> {
                if (a.isFinishing() || a.isDestroyed() || !d.isShowing()) return;
                if (ok && updated != null) updated.run();
                render.run();
                status.setText(ok ? "" : a.getString(R.string.agy_usage_unavailable));
                status.setVisibility(ok ? View.GONE : View.VISIBLE);
                refresh.setEnabled(true);
                refresh.setAlpha(1f);
            });
        });
        render.run();
        d.show();
        if (details.getChildCount() == 0) refresh.performClick();
    }

    private static LinearLayout groupCard(Context c, Usage.Group group) {
        LinearLayout card = column(c);
        card.setBackground(outlined(c, CARD2, 16, LINE, 1));
        card.setPaddingRelative(dp(c, 14), dp(c, 12), dp(c, 14), dp(c, 12));
        card.addView(title(c, group.label(c), 16), full());
        NumberFormat percent = NumberFormat.getPercentInstance(locale(c));
        for (Usage.Window window : group.windows) {
            int color = window.remaining <= 5 ? ERR : window.remaining <= 20
                    ? (DARK ? 0xFFF3BC67 : 0xFF895000) : OK;
            LinearLayout header = row(c);
            header.setGravity(Gravity.CENTER_VERTICAL);
            header.setPaddingRelative(0, dp(c, 10), 0, dp(c, 4));
            header.setContentDescription(window.remainingLine(c));
            header.setScreenReaderFocusable(true);
            TextView label = text(c, c.getString(window.fiveHours ? R.string.agy_usage_five_label
                    : R.string.agy_usage_week_label), 13, TEXT2);
            label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            header.addView(label, weight1());
            TextView value = single(monoText(c, percent.format(window.remaining / 100.0), 19, color));
            value.setTypeface(mono(c, 600));
            value.setPaddingRelative(dp(c, 8), 0, 0, 0);
            value.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            header.addView(value, wrap());
            card.addView(header, full());
            card.addView(new QuotaBar(c, window.remaining, color), new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(c, 6)));
            String reset = window.resetLine(c);
            if (reset != null) {
                TextView time = text(c, reset, 11, TEXT2);
                time.setBackground(outlined(c, CARD, 12, LINE, 1));
                time.setPaddingRelative(dp(c, 8), dp(c, 3), dp(c, 8), dp(c, 3));
                LinearLayout.LayoutParams tp = wrap();
                tp.topMargin = dp(c, 6);
                card.addView(time, tp);
            }
        }
        return card;
    }

    private static final class QuotaBar extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int remaining;
        private final int color;

        QuotaBar(Context c, int remaining, int color) {
            super(c);
            this.remaining = remaining;
            this.color = color;
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float width = getWidth(), height = getHeight(), radius = height / 2;
            paint.setColor(OUTLINE);
            canvas.drawRoundRect(0, 0, width, height, radius, radius, paint);
            if (remaining == 0) return;
            float fill = width * remaining / 100f;
            float start = getLayoutDirection() == View.LAYOUT_DIRECTION_RTL ? width - fill : 0;
            paint.setColor(color);
            canvas.drawRoundRect(start, 0, start + fill, height, radius, radius, paint);
        }
    }
}
