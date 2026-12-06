package com.srvr.mobile;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.res.ColorStateList;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * WeChat "Me"-style full-width settings menu embedded in MainActivity's bottom "设置" tab.
 * Each major category is collapsed into a single full-width row with an icon and opens its sub-page on click.
 */
final class SettingsPanel {
    private static final int ROW_BG = 0xff1b1b1b;
    private static final int CHEVRON_TINT = 0xff666666;
    private static final int GROUP_GAP_DP = 10;

    private final Activity activity;
    private final SoundLibrary library;

    private TextView overlaySummary;
    private TextView triggerSummary;
    private TextView gestureSummary;
    private TextView playbackSummary;
    private boolean attached;

    private final BroadcastReceiver overlayChanged = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            refreshSummaries();
        }
    };

    private final SharedPreferences.OnSharedPreferenceChangeListener settingsChanged = (prefs, key) -> {
        if (FloatingSettings.TAP_ACTION.equals(key)
                || PlaybackSettings.MASTER_VOLUME.equals(key)) {
            refreshSummaries();
        }
    };

    SettingsPanel(Activity activity, SoundLibrary library) {
        this.activity = activity;
        this.library = library;
    }

    void restoreState(Bundle state) {}

    void saveState(Bundle state) {}

    void onActivityResult(int request) {}

    void buildInto(LinearLayout container) {
        overlaySummary = addEntryRow(container, R.drawable.ic_set_overlay, "悬浮窗", 0,
                () -> openSection(SettingsActivity.SECTION_OVERLAY));
        triggerSummary = addEntryRow(container, R.drawable.ic_set_trigger, "固定触发热区", GROUP_GAP_DP,
                () -> openSection(SettingsActivity.SECTION_TRIGGER));
        gestureSummary = addEntryRow(container, R.drawable.ic_set_gesture, "手势", GROUP_GAP_DP,
                () -> openSection(SettingsActivity.SECTION_GESTURES));
        playbackSummary = addEntryRow(container, R.drawable.ic_set_playback, "播放", GROUP_GAP_DP,
                () -> openSection(SettingsActivity.SECTION_PLAYBACK));
        TextView aboutSummary = addEntryRow(container, R.drawable.ic_set_about,
                activity.getString(R.string.about_title), GROUP_GAP_DP,
                () -> activity.startActivity(new Intent(activity, AboutActivity.class)));
        aboutSummary.setText(appVersionName());
        attach();
    }

    private TextView addEntryRow(LinearLayout parent, int iconRes, String title, int topGapDp, Runnable onClick) {
        LinearLayout row = Ui.row(activity);
        row.setMinimumHeight(dp(56));
        row.setPadding(dp(18), dp(12), dp(14), dp(12));
        row.setClickable(true);
        row.setFocusable(true);
        row.setContentDescription(title);
        row.setBackground(new RippleDrawable(
                ColorStateList.valueOf(0x288de4a8),
                new ColorDrawable(ROW_BG),
                null));
        row.setOnClickListener(view -> onClick.run());

        ImageView icon = new ImageView(activity);
        icon.setImageResource(iconRes);
        icon.setColorFilter(Ui.ACCENT);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(24), dp(24));
        iconLp.setMarginEnd(dp(16));
        row.addView(icon, iconLp);

        TextView label = Ui.text(activity, title, 16, Ui.TEXT, false);
        label.setMaxLines(1);
        label.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(label, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));

        TextView summary = Ui.text(activity, "", 13, Ui.SECONDARY, false);
        summary.setMaxLines(1);
        summary.setEllipsize(TextUtils.TruncateAt.END);
        summary.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams summaryLp = new LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP);
        summaryLp.setMarginStart(dp(10));
        summaryLp.setMarginEnd(dp(6));
        row.addView(summary, summaryLp);

        ImageView chevron = new ImageView(activity);
        chevron.setImageResource(R.drawable.ic_chevron_right);
        chevron.setColorFilter(CHEVRON_TINT);
        chevron.setScaleType(ImageView.ScaleType.FIT_CENTER);
        row.addView(chevron, new LinearLayout.LayoutParams(dp(16), dp(16)));

        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP);
        rowLp.topMargin = dp(topGapDp);
        parent.addView(row, rowLp);
        return summary;
    }

    private void openSection(String section) {
        activity.startActivity(new Intent(activity, SettingsActivity.class)
                .putExtra(SettingsActivity.EXTRA_SECTION, section));
    }

    void attach() {
        if (attached) {
            refreshSummaries();
            return;
        }
        attached = true;
        library.preferences.registerOnSharedPreferenceChangeListener(settingsChanged);
        IntentFilter filter = new IntentFilter(OverlayService.STATE_CHANGED);
        filter.addAction(TriggerOverlayService.STATE_CHANGED);
        if (Build.VERSION.SDK_INT >= 33) {
            activity.registerReceiver(overlayChanged, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            activity.registerReceiver(overlayChanged, filter);
        }
        refreshSummaries();
    }

    void detach() {
        if (!attached) return;
        attached = false;
        try {
            activity.unregisterReceiver(overlayChanged);
        } catch (IllegalArgumentException ignored) {}
        library.preferences.unregisterOnSharedPreferenceChangeListener(settingsChanged);
    }

    void onResume() {
        if (attached) refreshSummaries();
    }

    private void refreshSummaries() {
        if (overlaySummary != null) {
            boolean running = OverlayService.isRunning();
            overlaySummary.setText(running ? "已开启" : "未开启");
            overlaySummary.setTextColor(running ? Ui.ACCENT : Ui.SECONDARY);
        }
        if (triggerSummary != null) {
            boolean running = TriggerOverlayService.isRunning();
            triggerSummary.setText(running ? "已开启" : "未开启");
            triggerSummary.setTextColor(running ? Ui.ACCENT : Ui.SECONDARY);
        }
        if (gestureSummary != null) {
            gestureSummary.setText(library.floating.tapAction().label);
        }
        if (playbackSummary != null) {
            playbackSummary.setText("总音量 " + library.playback.masterVolume() + "%");
        }
    }

    private String appVersionName() {
        try {
            PackageInfo info = activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0);
            return info.versionName == null ? "" : info.versionName;
        } catch (Throwable ignored) {
            return "";
        }
    }

    private int dp(int value) {
        return Ui.dp(activity, value);
    }
}
