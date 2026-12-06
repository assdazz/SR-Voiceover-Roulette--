package com.srvr.mobile;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.res.ColorStateList;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.RippleDrawable;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;

/**
 * Expanded WeChat-style full-width Virtual Microphone panel embedded directly in MainActivity's
 * bottom "虚拟麦克风" tab. All sections stay expanded inline with white inset dividers inside each
 * section and 10dp spacing between sections (no sub-page navigation needed).
 */
final class VirtuMicPanel implements VirtualMicController.Listener {
    private static final Uri SHIZUKU_RELEASES = Uri.parse("https://shizuku.rikka.app/download/");
    private static final String TEST_SOUND_ID = "sounds/11.wav";
    private static final int ROW_BG = 0xff1b1b1b;
    private static final int WHITE_DIVIDER = 0x33ffffff;
    private static final int CHEVRON_TINT = 0xff666666;
    private static final int ERROR_COLOR = 0xffff9b9b;
    private static final int GROUP_GAP_DP = 10;

    private static final String[] MODE_LABELS = {
            "常驻纯音效（微信/QQ/语音包推荐）",
            "仅放音效时接管（平时用手机原麦说话）",
            "常驻 + 混入真麦（实验性，受系统隐私限制）"
    };
    private static final String[] MODE_SHORT = {
            "常驻纯音效", "仅放音效接管", "常驻 + 混入真麦"
    };
    private static final int[] MODE_VALUES = {
            VirtualMicController.MODE_ALWAYS_SFX,
            VirtualMicController.MODE_ON_DEMAND,
            VirtualMicController.MODE_MIX_REAL_MIC
    };

    private final Activity activity;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final VirtualMicController controller;
    private final AudioManager audio;
    private final SoundLibrary.Sound testSound;

    private SoundPlayer.Playback testPlayback;
    private boolean attached;
    private boolean updatingControls;

    // Block 1: Main switch
    private Switch micSwitch;
    private TextView micSubtitle;
    private TextView micError;

    // Block 2: Shizuku status & actions
    private TextView installValue;
    private TextView serviceValue;
    private TextView grantValue;
    private Button openShizukuBtn;
    private Button grantShizukuBtn;
    private Button stopShizukuBtn;

    // Block 3: Mode & volumes
    private final TextView[] modeTitleViews = new TextView[3];
    private final ImageView[] modeCheckViews = new ImageView[3];
    private TextView modeHint;
    private Switch localMonitorSwitch;
    private Switch duckMicSwitch;
    private View duckMicRow;

    // Block 4: Test & diagnostics
    private Button stopTestBtn;
    private TextView testStatus;
    private TextView inputs;
    private TextView diagnostics;

    private final AudioDeviceCallback inputChanges = new AudioDeviceCallback() {
        @Override public void onAudioDevicesAdded(AudioDeviceInfo[] devices) {
            main.post(VirtuMicPanel.this::refreshInputs);
        }

        @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] devices) {
            main.post(VirtuMicPanel.this::refreshInputs);
        }
    };

    private final Runnable pollTask = new Runnable() {
        @Override public void run() {
            if (!attached) return;
            refreshDiagnostics();
            if (controller != null && controller.isActive()) {
                main.postDelayed(this, 1000);
            }
        }
    };

    VirtuMicPanel(Activity activity) {
        this.activity = activity;
        this.controller = VirtualMicController.get(activity);
        this.audio = activity.getSystemService(AudioManager.class);
        this.testSound = SoundLibrary.get(activity).soundById(TEST_SOUND_ID);
    }

    void buildInto(LinearLayout container) {
        buildSwitchBlock(container);
        buildShizukuBlock(container);
        buildMixingBlock(container);
        buildTestBlock(container);
        attach();
    }

    private LinearLayout groupBlock(LinearLayout parent, int topGapDp) {
        LinearLayout block = Ui.column(activity);
        block.setBackground(Ui.shape(activity, ROW_BG, 10, 0));
        block.setClipToOutline(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP);
        lp.topMargin = dp(topGapDp);
        parent.addView(block, lp);
        return block;
    }

    private void addSectionHeader(LinearLayout group, int iconRes, String title) {
        LinearLayout row = Ui.row(activity);
        row.setMinimumHeight(dp(46));
        row.setPadding(dp(16), dp(10), dp(16), dp(10));

        ImageView icon = new ImageView(activity);
        icon.setImageResource(iconRes);
        icon.setColorFilter(Ui.ACCENT);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(20), dp(20));
        iconLp.setMarginEnd(dp(10));
        row.addView(icon, iconLp);

        TextView heading = Ui.text(activity, title, 14, Ui.ACCENT, true);
        if (Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
        row.addView(heading, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
        group.addView(row, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));
    }

    private void addWhiteDivider(LinearLayout group) {
        View line = new View(activity);
        line.setBackgroundColor(WHITE_DIVIDER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.MATCH, Math.max(1, dp(0.6f)));
        lp.setMarginStart(dp(16));
        group.addView(line, lp);
    }

    private void buildSwitchBlock(LinearLayout container) {
        LinearLayout block = groupBlock(container, 0);

        LinearLayout toggleRow = Ui.row(activity);
        toggleRow.setMinimumHeight(dp(60));
        toggleRow.setPadding(dp(16), dp(12), dp(16), dp(12));

        ImageView micIcon = new ImageView(activity);
        micIcon.setImageResource(R.drawable.ic_microphone);
        micIcon.setColorFilter(Ui.ACCENT);
        micIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams micIconLp = new LinearLayout.LayoutParams(dp(24), dp(24));
        micIconLp.setMarginEnd(dp(14));
        toggleRow.addView(micIcon, micIconLp);

        LinearLayout titleCol = Ui.column(activity);
        Ui.below(titleCol, Ui.text(activity, "内置虚拟麦克风", 16, Ui.TEXT, true), 0);
        micSubtitle = Ui.text(activity, "", 12, Ui.SECONDARY, false);
        micSubtitle.setMaxLines(2);
        micSubtitle.setEllipsize(TextUtils.TruncateAt.END);
        Ui.below(titleCol, micSubtitle, 2);
        toggleRow.addView(titleCol, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));

        micSwitch = styledSwitch();
        micSwitch.setContentDescription("开启或关闭内置虚拟麦克风");
        micSwitch.setOnCheckedChangeListener((btn, checked) -> {
            if (updatingControls) return;
            if (checked) controller.start();
            else controller.stop();
        });
        LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP);
        swLp.setMarginStart(dp(8));
        toggleRow.addView(micSwitch, swLp);
        block.addView(toggleRow, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));

        micError = Ui.text(activity, "", 13, ERROR_COLOR, false);
        micError.setPadding(dp(16), dp(10), dp(16), dp(12));
        micError.setBackgroundColor(0xff2b1616);
        micError.setLineSpacing(dp(3), 1.0f);
        micError.setVisibility(View.GONE);
        block.addView(micError, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));
    }

    private void buildShizukuBlock(LinearLayout container) {
        LinearLayout group = groupBlock(container, GROUP_GAP_DP);
        addSectionHeader(group, R.drawable.ic_mic_shizuku, "Shizuku 权限状态");

        addWhiteDivider(group);
        addInfoRow(group, "系统版本", "Android " + Build.VERSION.RELEASE + " · API " + Build.VERSION.SDK_INT);
        addWhiteDivider(group);
        installValue = addInfoRow(group, "安装状态", "");
        addWhiteDivider(group);
        serviceValue = addInfoRow(group, "服务状态", "");
        addWhiteDivider(group);
        grantValue = addInfoRow(group, "应用授权", "");

        addWhiteDivider(group);
        LinearLayout btnBox = Ui.column(activity);
        btnBox.setPadding(dp(16), dp(12), dp(16), dp(14));

        LinearLayout row1 = Ui.row(activity);
        openShizukuBtn = Ui.button(activity, "打开 Shizuku", false);
        openShizukuBtn.setOnClickListener(view -> launchShizuku());
        Ui.weighted(row1, openShizukuBtn, 0);
        grantShizukuBtn = Ui.button(activity, "申请授权", true);
        grantShizukuBtn.setOnClickListener(view -> controller.requestShizukuPermission());
        Ui.weighted(row1, grantShizukuBtn, 8);
        Ui.below(btnBox, row1, 0);

        LinearLayout row2 = Ui.row(activity);
        Button refreshBtn = Ui.button(activity, "刷新状态", false);
        refreshBtn.setOnClickListener(view -> refreshAll());
        Ui.weighted(row2, refreshBtn, 0);
        stopShizukuBtn = Ui.button(activity, "关闭调试与后台", false);
        stopShizukuBtn.setOnClickListener(view -> confirmStopShizuku());
        Ui.weighted(row2, stopShizukuBtn, 8);
        Ui.below(btnBox, row2, 8);

        group.addView(btnBox, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));
    }

    private void buildMixingBlock(LinearLayout container) {
        LinearLayout group = groupBlock(container, GROUP_GAP_DP);
        addSectionHeader(group, R.drawable.ic_mic_mode, "工作模式与音量");

        addWhiteDivider(group);
        LinearLayout modeBox = Ui.column(activity);
        modeBox.setPadding(dp(16), dp(10), dp(16), dp(12));
        TextView modeHeading = Ui.text(activity, "工作模式", 14, Ui.TEXT, false);
        modeBox.addView(modeHeading, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));

        LinearLayout modeFrame = Ui.column(activity);
        modeFrame.setBackground(Ui.shape(activity, 0xff141414, 10, 0x44ffffff));
        modeFrame.setClipToOutline(true);

        for (int i = 0; i < MODE_VALUES.length; i++) {
            if (i > 0) {
                View sep = new View(activity);
                sep.setBackgroundColor(WHITE_DIVIDER);
                modeFrame.addView(sep, new LinearLayout.LayoutParams(Ui.MATCH, Math.max(1, dp(0.6f))));
            }
            final int modeVal = MODE_VALUES[i];
            LinearLayout optRow = Ui.row(activity);
            optRow.setMinimumHeight(dp(46));
            optRow.setPadding(dp(14), dp(10), dp(14), dp(10));
            optRow.setClickable(true);
            optRow.setFocusable(true);
            optRow.setBackground(new RippleDrawable(
                    ColorStateList.valueOf(0x288de4a8),
                    new ColorDrawable(0x00000000),
                    null));
            optRow.setOnClickListener(view -> {
                controller.setMode(modeVal);
                refreshModes();
            });

            TextView label = Ui.text(activity, MODE_LABELS[i], 14, Ui.TEXT, false);
            label.setMaxLines(2);
            label.setEllipsize(TextUtils.TruncateAt.END);
            optRow.addView(label, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));

            ImageView check = new ImageView(activity);
            check.setImageResource(R.drawable.ic_check);
            check.setColorFilter(Ui.ACCENT);
            check.setScaleType(ImageView.ScaleType.FIT_CENTER);
            check.setVisibility(View.INVISIBLE);
            LinearLayout.LayoutParams checkLp = new LinearLayout.LayoutParams(dp(20), dp(20));
            checkLp.setMarginStart(dp(10));
            optRow.addView(check, checkLp);

            modeTitleViews[i] = label;
            modeCheckViews[i] = check;
            modeFrame.addView(optRow, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));
        }

        LinearLayout.LayoutParams frameLp = new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP);
        frameLp.topMargin = dp(8);
        modeBox.addView(modeFrame, frameLp);

        modeHint = Ui.text(activity, "", 12, Ui.SECONDARY, false);
        LinearLayout.LayoutParams hintLp = new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP);
        hintLp.topMargin = dp(8);
        modeBox.addView(modeHint, hintLp);
        group.addView(modeBox, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));

        addWhiteDivider(group);
        localMonitorSwitch = addSwitchRow(group, "本机同时监听", "关闭则手机静音、仅发往虚拟麦", checked -> {
            if (!updatingControls) controller.setLocalMonitor(checked);
        });

        addWhiteDivider(group);
        LinearLayout duckRow = Ui.row(activity);
        duckRow.setMinimumHeight(dp(58));
        duckRow.setPadding(dp(16), dp(10), dp(16), dp(10));
        LinearLayout duckCol = Ui.column(activity);
        Ui.below(duckCol, Ui.text(activity, "放音效时压低真麦", 16, Ui.TEXT, false), 0);
        Ui.below(duckCol, Ui.text(activity, "仅「常驻 + 混入真麦」模式生效", 12, Ui.SECONDARY, false), 2);
        duckRow.addView(duckCol, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
        duckMicSwitch = styledSwitch();
        duckMicSwitch.setOnCheckedChangeListener((btn, checked) -> {
            if (!updatingControls) controller.setDuckMicOnSfx(checked);
        });
        duckRow.addView(duckMicSwitch, new LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP));
        duckMicRow = duckRow;
        group.addView(duckRow, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));

        addWhiteDivider(group);
        addSliderRow(group, "虚拟麦音效音量", controller.sfxGainPercent(), 0, 200, 5,
                value -> value + "%", value -> controller.setSfxGainPercent(value));

        addWhiteDivider(group);
        addSliderRow(group, "真实麦克风音量（仅混入真麦生效）", controller.realMicGainPercent(), 0, 200, 5,
                value -> value + "%", value -> controller.setRealMicGainPercent(value));
    }

    private void buildTestBlock(LinearLayout container) {
        LinearLayout group = groupBlock(container, GROUP_GAP_DP);
        addSectionHeader(group, R.drawable.ic_mic_diag, "发送测试与诊断");

        addWhiteDivider(group);
        LinearLayout testBox = Ui.column(activity);
        testBox.setPadding(dp(16), dp(12), dp(16), dp(12));
        String sample = testSound == null ? "测试音效缺失" : "测试音效 · " + testSound.title();
        Ui.below(testBox, Ui.text(activity, sample, 14, Ui.TEXT, true), 0);

        LinearLayout btnRow = Ui.row(activity);
        Button playBtn = Ui.button(activity, "发送测试音", true);
        playBtn.setEnabled(testSound != null);
        playBtn.setOnClickListener(view -> startTest());
        Ui.weighted(btnRow, playBtn, 0);
        stopTestBtn = Ui.button(activity, "停止测试音", false);
        stopTestBtn.setOnClickListener(view -> endTest());
        Ui.weighted(btnRow, stopTestBtn, 8);
        Ui.below(testBox, btnRow, 8);

        testStatus = Ui.text(activity, "先开启虚拟麦克风，再打开微信/QQ录音或游戏开麦即可验证。", 13, Ui.SECONDARY, false);
        testStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        Ui.below(testBox, testStatus, 8);
        group.addView(testBox, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));

        addWhiteDivider(group);
        LinearLayout inputRow = Ui.column(activity);
        inputRow.setPadding(dp(16), dp(12), dp(16), dp(12));
        Ui.below(inputRow, Ui.text(activity, "系统录音设备", 14, Ui.TEXT, false), 0);
        inputs = Ui.text(activity, "", 13, Ui.SECONDARY, false);
        Ui.below(inputRow, inputs, 4);
        group.addView(inputRow, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));

        addWhiteDivider(group);
        LinearLayout diagBox = Ui.column(activity);
        diagBox.setPadding(dp(16), dp(12), dp(16), dp(14));
        Ui.below(diagBox, Ui.text(activity, "远端服务诊断", 14, Ui.TEXT, false), 0);
        diagnostics = Ui.text(activity, "", 12, Ui.SECONDARY, false);
        diagnostics.setLineSpacing(dp(2), 1.0f);
        diagnostics.setPadding(dp(12), dp(10), dp(12), dp(10));
        diagnostics.setBackground(Ui.shape(activity, 0xff141414, 10, 0x44ffffff));
        Ui.below(diagBox, diagnostics, 8);
        group.addView(diagBox, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));
    }

    private TextView addInfoRow(LinearLayout group, String label, String initialValue) {
        LinearLayout row = Ui.row(activity);
        row.setMinimumHeight(dp(50));
        row.setPadding(dp(16), dp(11), dp(16), dp(11));
        row.addView(Ui.text(activity, label, 15, Ui.TEXT, false),
                new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
        TextView value = Ui.text(activity, initialValue, 14, Ui.SECONDARY, false);
        value.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams valLp = new LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP);
        valLp.setMarginStart(dp(12));
        row.addView(value, valLp);
        group.addView(row, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));
        return value;
    }

    private LinearLayout createActionRow(String label, String value, int labelColor, Runnable onClick) {
        LinearLayout row = Ui.row(activity);
        row.setMinimumHeight(dp(52));
        row.setPadding(dp(16), dp(11), dp(14), dp(11));
        row.setClickable(true);
        row.setFocusable(true);
        row.setBackground(new RippleDrawable(
                ColorStateList.valueOf(0x288de4a8),
                new ColorDrawable(ROW_BG),
                null));
        row.setOnClickListener(view -> onClick.run());

        row.addView(Ui.text(activity, label, 15, labelColor, false),
                new LinearLayout.LayoutParams(0, Ui.WRAP, 1));

        TextView rightText = Ui.text(activity, value, 13, Ui.SECONDARY, false);
        LinearLayout.LayoutParams valueLp = new LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP);
        valueLp.setMarginStart(dp(8));
        valueLp.setMarginEnd(dp(6));
        row.addView(rightText, valueLp);

        ImageView chevron = new ImageView(activity);
        chevron.setImageResource(R.drawable.ic_chevron_right);
        chevron.setColorFilter(CHEVRON_TINT);
        row.addView(chevron, new LinearLayout.LayoutParams(dp(16), dp(16)));
        return row;
    }

    private Switch addSwitchRow(LinearLayout group, String label, String subtitle, Consumer<Boolean> onToggle) {
        LinearLayout row = Ui.row(activity);
        row.setMinimumHeight(dp(58));
        row.setPadding(dp(16), dp(10), dp(16), dp(10));
        LinearLayout col = Ui.column(activity);
        Ui.below(col, Ui.text(activity, label, 15, Ui.TEXT, false), 0);
        if (subtitle != null && !subtitle.isEmpty()) {
            Ui.below(col, Ui.text(activity, subtitle, 12, Ui.SECONDARY, false), 2);
        }
        row.addView(col, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
        Switch sw = styledSwitch();
        sw.setOnCheckedChangeListener((btn, checked) -> onToggle.accept(checked));
        row.addView(sw, new LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP));
        group.addView(row, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));
        return sw;
    }

    private void addSliderRow(LinearLayout group, String label, int current, int min, int max, int step,
            IntFunction<String> format, IntConsumer change) {
        LinearLayout row = Ui.column(activity);
        row.setPadding(dp(16), dp(12), dp(16), dp(8));

        LinearLayout header = Ui.row(activity);
        header.addView(Ui.text(activity, label, 15, Ui.TEXT, false),
                new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
        TextView amount = Ui.text(activity, format.apply(current), 14, Ui.ACCENT, true);
        header.addView(amount);
        Ui.below(row, header, 0);

        SeekBar bar = new SeekBar(activity);
        bar.setContentDescription(label + "，" + amount.getText());
        bar.setMax((max - min) / step);
        bar.setProgress((current - min) / step);
        bar.setMinimumHeight(dp(44));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (!fromUser) return;
                int value = min + step * progress;
                amount.setText(format.apply(value));
                bar.setContentDescription(label + "，" + amount.getText());
                change.accept(value);
            }

            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        Ui.below(row, bar, 2);
        group.addView(row, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));
    }

    private Switch styledSwitch() {
        Switch sw = new Switch(activity);
        sw.setMinHeight(dp(44));
        int[][] states = new int[][] {
                new int[] {android.R.attr.state_checked},
                new int[] {}
        };
        sw.setThumbTintList(new ColorStateList(states, new int[] {Ui.ACCENT, 0xffd0d0d0}));
        sw.setTrackTintList(new ColorStateList(states, new int[] {0x668de4a8, 0xff444444}));
        return sw;
    }

    void attach() {
        if (attached) {
            refreshAll();
            return;
        }
        attached = true;
        controller.addListener(this);
        if (audio != null) audio.registerAudioDeviceCallback(inputChanges, main);
        refreshAll();
    }

    void onResume() {
        if (attached) refreshAll();
    }

    void onPause() {
        main.removeCallbacks(pollTask);
    }

    void detach() {
        main.removeCallbacks(pollTask);
        if (attached) {
            attached = false;
            controller.removeListener(this);
            if (audio != null) {
                try {
                    audio.unregisterAudioDeviceCallback(inputChanges);
                } catch (Throwable ignored) {}
            }
        }
        if (testPlayback != null) {
            testPlayback.stop();
            testPlayback = null;
        }
    }

    @Override public void onVirtualMicStateChanged() {
        if (attached) refreshAll();
    }

    private void chooseMode() {
        int currentMode = controller.mode();
        int checked = 0;
        for (int i = 0; i < MODE_VALUES.length; i++) {
            if (MODE_VALUES[i] == currentMode) {
                checked = i;
                break;
            }
        }
        new AlertDialog.Builder(activity)
                .setTitle("选择虚拟麦克风工作模式")
                .setSingleChoiceItems(MODE_LABELS, checked, (dialog, which) -> {
                    controller.setMode(MODE_VALUES[which]);
                    dialog.dismiss();
                    refreshModes();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void confirmStopShizuku() {
        new AlertDialog.Builder(activity)
                .setTitle("关闭无线调试与 Shizuku 后台？")
                .setMessage("将停止虚拟麦克风、穿透热区与 Shizuku 守护进程，并自动关闭系统「无线调试」开关（不影响有线 USB 调试）。\n\n下次使用时，打开无线调试并在 Shizuku 点启动即可。")
                .setPositiveButton("确认关闭", (dialog, which) -> {
                    controller.shutdownDebuggingAndShizuku();
                    toast("正在关闭无线调试与 Shizuku 后台…");
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void refreshAll() {
        if (micSwitch == null) return;
        refreshSwitch();
        refreshShizuku();
        refreshModes();
        refreshInputs();
        refreshDiagnostics();
        showTestStatus(testPlayback != null ? "正在播放测试音…" : "是否收到音效，以录音回听或队友听感为准。");

        main.removeCallbacks(pollTask);
        if (attached && controller.isActive()) {
            main.postDelayed(pollTask, 1000);
        }
    }

    private void refreshSwitch() {
        boolean active = controller.isActive();
        boolean busy = controller.isBusy();

        updatingControls = true;
        micSwitch.setChecked(active || busy);
        micSwitch.setEnabled(!busy);
        updatingControls = false;

        if (micSubtitle != null) {
            micSubtitle.setText(busy ? "正在连接 Shizuku…" : controller.statusSummary());
            micSubtitle.setTextColor(active ? Ui.ACCENT : Ui.SECONDARY);
        }

        if (micError != null) {
            String err = controller.lastError();
            if (err == null || err.isEmpty()) {
                micError.setVisibility(View.GONE);
            } else {
                micError.setVisibility(View.VISIBLE);
                micError.setText(err);
            }
        }
    }

    private void refreshShizuku() {
        if (installValue == null) return;
        PackageInfo info = controller.shizukuPackageInfo();
        boolean running = controller.isShizukuRunning();
        boolean granted = controller.hasShizukuPermission();

        installValue.setText(info == null ? "未安装 Shizuku"
                : "已安装" + (info.versionName != null ? "（" + info.versionName + "）" : ""));
        if (!running) {
            serviceValue.setText("未运行");
            serviceValue.setTextColor(Ui.SECONDARY);
        } else {
            int uid = controller.shizukuUid();
            String mode = uid == 0 ? "Root (UID 0)" : (uid == Process.SHELL_UID ? "ADB (UID 2000)" : "UID " + uid);
            serviceValue.setText("已运行 · " + mode);
            serviceValue.setTextColor(Ui.ACCENT);
        }
        grantValue.setText(granted ? "已授权" : (running ? "未授权" : "等待服务启动"));
        grantValue.setTextColor(granted ? Ui.ACCENT : Ui.SECONDARY);

        if (openShizukuBtn != null) {
            openShizukuBtn.setText(info == null ? "下载 Shizuku" : "打开 Shizuku");
        }
        if (grantShizukuBtn != null) {
            boolean canGrant = running && !granted;
            grantShizukuBtn.setEnabled(canGrant);
            grantShizukuBtn.setAlpha(canGrant ? 1f : 0.46f);
            grantShizukuBtn.setText(granted ? "已授权" : "申请授权");
        }
        if (stopShizukuBtn != null) {
            boolean canStop = running && granted;
            stopShizukuBtn.setEnabled(canStop);
            stopShizukuBtn.setAlpha(canStop ? 1f : 0.46f);
            stopShizukuBtn.setBackground(Ui.shape(activity, canStop ? 0xff4a2525 : Ui.CONTROL, 12,
                    canStop ? ERROR_COLOR : 0));
        }
    }

    private void refreshModes() {
        if (modeTitleViews[0] == null) return;
        int mode = controller.mode();
        for (int i = 0; i < MODE_VALUES.length; i++) {
            boolean selected = MODE_VALUES[i] == mode;
            if (modeTitleViews[i] != null) {
                modeTitleViews[i].setTextColor(selected ? Ui.ACCENT : Ui.TEXT);
            }
            if (modeCheckViews[i] != null) {
                modeCheckViews[i].setVisibility(selected ? View.VISIBLE : View.INVISIBLE);
            }
        }
        if (modeHint != null) {
            modeHint.setText(switch (mode) {
                case VirtualMicController.MODE_ON_DEMAND ->
                        "平时用原机真麦说话，播放轮盘音效时自动接管并播完恢复。";
                case VirtualMicController.MODE_MIX_REAL_MIC ->
                        "尝试同时采集真麦与轮盘混音（Android 13+ 受后台录音限制）。";
                default ->
                        "持续接管麦克风通道，微信/QQ/游戏一开麦就能清晰收到轮盘音效。";
            });
        }
        updatingControls = true;
        if (localMonitorSwitch != null) localMonitorSwitch.setChecked(controller.localMonitor());
        boolean mixMode = mode == VirtualMicController.MODE_MIX_REAL_MIC;
        if (duckMicSwitch != null) {
            duckMicSwitch.setChecked(controller.duckMicOnSfx());
            duckMicSwitch.setEnabled(mixMode);
        }
        if (duckMicRow != null) duckMicRow.setAlpha(mixMode ? 1f : 0.46f);
        updatingControls = false;
    }

    private void refreshInputs() {
        if (inputs == null) return;
        Set<String> names = new LinkedHashSet<>();
        if (audio != null) {
            for (AudioDeviceInfo device : audio.getDevices(AudioManager.GET_DEVICES_INPUTS)) {
                names.add(switch (device.getType()) {
                    case AudioDeviceInfo.TYPE_BUILTIN_MIC -> "内置麦克风";
                    case AudioDeviceInfo.TYPE_REMOTE_SUBMIX -> "系统回环输入 (REMOTE_SUBMIX)";
                    case AudioDeviceInfo.TYPE_WIRED_HEADSET -> "有线耳麦";
                    case AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET -> "蓝牙耳麦";
                    case AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET -> "USB 音频输入";
                    default -> device.getProductName().toString();
                });
            }
        }
        inputs.setText(names.isEmpty() ? "未报告输入设备" : String.join("、", names));
    }

    private void refreshDiagnostics() {
        if (diagnostics == null) return;
        String raw = controller.pollDiagnostics();
        if (raw == null || raw.isEmpty()) {
            diagnostics.setText("虚拟麦克风尚未启动");
        } else {
            diagnostics.setText(raw);
        }
    }

    private void launchShizuku() {
        if (controller.shizukuPackageInfo() == null) {
            open(new Intent(Intent.ACTION_VIEW, SHIZUKU_RELEASES), "无法打开 Shizuku 下载页");
            return;
        }
        Intent launch = activity.getPackageManager().getLaunchIntentForPackage(VirtualMicController.SHIZUKU_PACKAGE);
        if (launch == null) toast("系统找不到 Shizuku 启动入口");
        else open(launch, "无法打开 Shizuku");
    }

    private void startTest() {
        if (testSound == null) return;
        if (testPlayback != null) testPlayback.stop();
        testPlayback = SoundPlayer.playTest(activity, testSound, () -> {
            String suffix = controller.isActive() ? "（已同步推入虚拟麦）" : "（虚拟麦未开启，仅本地试听）";
            if (testStatus != null) testStatus.setText("正在播放测试音…" + suffix);
        }, () -> {
            testPlayback = null;
            showTestStatus("测试播放已结束，请检查录音或队友听感。");
            refreshDiagnostics();
        });
        showTestStatus(testPlayback == null ? "无法开始播放测试音。" : "正在准备测试音…");
    }

    private void endTest() {
        if (testPlayback != null) testPlayback.stop();
        showTestStatus("测试播放已停止。");
    }

    private void showTestStatus(String message) {
        if (stopTestBtn != null) {
            boolean active = testPlayback != null;
            stopTestBtn.setEnabled(active);
            stopTestBtn.setAlpha(active ? 1f : 0.46f);
        }
        if (testStatus != null) testStatus.setText(message);
    }

    private void open(Intent intent, String failure) {
        try {
            activity.startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException e) {
            toast(failure);
        }
    }

    private int dp(float value) {
        return Ui.dp(activity, value);
    }

    private void toast(String message) {
        Toast.makeText(activity, message, Toast.LENGTH_SHORT).show();
    }
}
