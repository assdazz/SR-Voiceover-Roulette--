package com.srvr.mobile;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.res.ColorStateList;
import android.graphics.Insets;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.RippleDrawable;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;

public final class VirtuMicActivity extends Activity implements VirtualMicController.Listener {
    static final String EXTRA_SECTION = "com.srvr.mobile.VIRTUMIC_SECTION";
    static final String SECTION_SHIZUKU = "shizuku";
    static final String SECTION_MIXING = "mixing";
    static final String SECTION_TEST = "test";

    private static final Uri SHIZUKU_RELEASES = Uri.parse("https://shizuku.rikka.app/download/");
    private static final String TEST_SOUND_ID = "sounds/11.wav";
    private static final int ROW_BG = 0xff1b1b1b;
    private static final int WHITE_DIVIDER = 0x33ffffff;
    private static final int CHEVRON_TINT = 0xff666666;
    private static final int ERROR_COLOR = 0xffff9b9b;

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

    private final Handler main = new Handler(Looper.getMainLooper());

    private VirtualMicController controller;
    private AudioManager audio;
    private SoundLibrary.Sound testSound;
    private SoundPlayer.Playback testPlayback;
    private String section;
    private boolean updatingControls;

    // Shizuku section views
    private TextView installValue;
    private TextView serviceValue;
    private TextView grantValue;
    private TextView openShizukuLabel;
    private View grantRow;
    private TextView grantRowValue;
    private View stopShizukuRow;

    // Mixing section views
    private TextView modeValue;
    private TextView modeHint;
    private Switch localMonitorSwitch;
    private Switch duckMicSwitch;
    private View duckMicRow;

    // Test section views
    private View playTestRow;
    private View stopTestRow;
    private TextView testStatus;
    private TextView inputs;
    private TextView diagnostics;

    private final AudioDeviceCallback inputChanges = new AudioDeviceCallback() {
        @Override public void onAudioDevicesAdded(AudioDeviceInfo[] devices) {
            main.post(VirtuMicActivity.this::refreshInputs);
        }

        @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] devices) {
            main.post(VirtuMicActivity.this::refreshInputs);
        }
    };

    private final Runnable pollTask = new Runnable() {
        @Override public void run() {
            refreshDiagnostics();
            if (controller != null && controller.isActive()) {
                main.postDelayed(this, 1000);
            }
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        controller = VirtualMicController.get(this);
        audio = getSystemService(AudioManager.class);
        testSound = SoundLibrary.get(this).soundById(TEST_SOUND_ID);
        section = getIntent() != null ? getIntent().getStringExtra(EXTRA_SECTION) : null;
        buildScreen();
    }

    @Override protected void onStart() {
        super.onStart();
        controller.addListener(this);
        if (audio != null && (section == null || SECTION_TEST.equals(section))) {
            audio.registerAudioDeviceCallback(inputChanges, main);
        }
    }

    @Override protected void onResume() {
        super.onResume();
        refreshAll();
    }

    @Override protected void onPause() {
        main.removeCallbacks(pollTask);
        super.onPause();
    }

    @Override protected void onStop() {
        controller.removeListener(this);
        if (audio != null) {
            try {
                audio.unregisterAudioDeviceCallback(inputChanges);
            } catch (Throwable ignored) {}
        }
        if (testPlayback != null) endTest();
        super.onStop();
    }

    @Override public void onVirtualMicStateChanged() {
        refreshAll();
    }

    private String pageTitle() {
        if (SECTION_SHIZUKU.equals(section)) return "Shizuku 权限状态";
        if (SECTION_MIXING.equals(section)) return "工作模式与音量";
        if (SECTION_TEST.equals(section)) return "发送测试与诊断";
        return getString(R.string.virtumic_title);
    }

    private void buildScreen() {
        LinearLayout root = Ui.column(this);
        root.setBackgroundColor(Ui.BG);

        LinearLayout topBar = Ui.column(this);
        topBar.setBackgroundColor(Ui.NAV_BG);
        LinearLayout toolbar = Ui.row(this);
        toolbar.setPadding(dp(8), dp(6), dp(16), dp(6));
        toolbar.setMinimumHeight(dp(52));

        Button back = Ui.button(this, "‹", false);
        back.setTextSize(26);
        back.setTextColor(Ui.TEXT);
        back.setBackground(new RippleDrawable(ColorStateList.valueOf(0x288de4a8), null, null));
        back.setPadding(0, 0, 0, 0);
        back.setContentDescription("返回");
        back.setOnClickListener(view -> finish());
        toolbar.addView(back, new LinearLayout.LayoutParams(dp(44), dp(44)));

        TextView title = Ui.text(this, pageTitle(), 19, Ui.TEXT, true);
        if (Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        LinearLayout.LayoutParams titleLayout = new LinearLayout.LayoutParams(0, Ui.WRAP, 1);
        titleLayout.setMarginStart(dp(4));
        toolbar.addView(title, titleLayout);

        topBar.addView(toolbar, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));
        View topDivider = new View(this);
        topDivider.setBackgroundColor(Ui.LINE);
        topBar.addView(topDivider, new LinearLayout.LayoutParams(Ui.MATCH, dp(1)));
        root.addView(topBar, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));

        FrameLayout contentHost = new FrameLayout(this);
        contentHost.setBackgroundColor(Ui.BG);
        ScrollView scroll = new ScrollView(this) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                int maxW = Math.min(MeasureSpec.getSize(widthSpec), dp(560));
                super.onMeasure(MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.EXACTLY), heightSpec);
            }
        };
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout body = Ui.column(this);
        body.setPadding(0, dp(10), 0, dp(24));
        scroll.addView(body, new ScrollView.LayoutParams(Ui.MATCH, Ui.WRAP));
        contentHost.addView(scroll, new FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH, Gravity.CENTER_HORIZONTAL));
        root.addView(contentHost, new LinearLayout.LayoutParams(Ui.MATCH, 0, 1));

        if (SECTION_SHIZUKU.equals(section)) {
            buildShizukuSection(body, 0);
        } else if (SECTION_MIXING.equals(section)) {
            buildMixingSection(body, 0);
        } else if (SECTION_TEST.equals(section)) {
            buildTestSection(body, 0);
        } else {
            buildShizukuSection(body, 0);
            buildMixingSection(body, 10);
            buildTestSection(body, 10);
        }

        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                Insets safe = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                topBar.setPadding(safe.left, safe.top, safe.right, 0);
                contentHost.setPadding(safe.left, 0, safe.right, safe.bottom);
                return insets;
            });
        } else {
            getWindow().setStatusBarColor(Ui.NAV_BG);
            getWindow().setNavigationBarColor(Ui.BG);
        }

        setContentView(root);
        root.requestApplyInsets();
    }

    private LinearLayout groupBlock(LinearLayout parent, int topGapDp) {
        LinearLayout block = Ui.column(this);
        block.setBackgroundColor(ROW_BG);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP);
        lp.topMargin = dp(topGapDp);
        parent.addView(block, lp);
        return block;
    }

    private void addWhiteDivider(LinearLayout group) {
        View line = new View(this);
        line.setBackgroundColor(WHITE_DIVIDER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.MATCH, Math.max(1, dp(0.6f)));
        lp.setMarginStart(dp(16));
        group.addView(line, lp);
    }

    private void buildShizukuSection(LinearLayout parent, int topGapDp) {
        LinearLayout infoGroup = groupBlock(parent, topGapDp);
        addInfoRow(infoGroup, "系统版本", "Android " + Build.VERSION.RELEASE + " · API " + Build.VERSION.SDK_INT);
        addWhiteDivider(infoGroup);
        installValue = addInfoRow(infoGroup, "安装状态", "");
        addWhiteDivider(infoGroup);
        serviceValue = addInfoRow(infoGroup, "服务状态", "");
        addWhiteDivider(infoGroup);
        grantValue = addInfoRow(infoGroup, "应用授权", "");

        LinearLayout actionGroup = groupBlock(parent, 10);
        LinearLayout openRow = createActionRow("打开 Shizuku", "", Ui.TEXT, this::launchShizuku);
        openShizukuLabel = (TextView) openRow.getChildAt(0);
        actionGroup.addView(openRow, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));

        addWhiteDivider(actionGroup);
        LinearLayout gRow = createActionRow("申请 Shizuku 授权", "", Ui.TEXT,
                () -> controller.requestShizukuPermission());
        grantRow = gRow;
        grantRowValue = (TextView) gRow.getChildAt(1);
        actionGroup.addView(gRow, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));

        addWhiteDivider(actionGroup);
        actionGroup.addView(createActionRow("刷新权限状态", "", Ui.TEXT, this::refreshAll),
                new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));

        LinearLayout dangerGroup = groupBlock(parent, 10);
        stopShizukuRow = createActionRow("关闭无线调试与 Shizuku 后台", "", ERROR_COLOR, this::confirmStopShizuku);
        dangerGroup.addView(stopShizukuRow, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));
    }

    private void buildMixingSection(LinearLayout parent, int topGapDp) {
        LinearLayout modeGroup = groupBlock(parent, topGapDp);

        // Mode picker row with explanation subtitle
        LinearLayout modeRow = Ui.row(this);
        modeRow.setMinimumHeight(dp(60));
        modeRow.setPadding(dp(16), dp(12), dp(14), dp(12));
        modeRow.setClickable(true);
        modeRow.setFocusable(true);
        modeRow.setBackground(new RippleDrawable(
                ColorStateList.valueOf(0x288de4a8),
                new ColorDrawable(ROW_BG),
                null));
        modeRow.setOnClickListener(view -> chooseMode());
        LinearLayout modeLeft = Ui.column(this);
        Ui.below(modeLeft, Ui.text(this, "工作模式", 16, Ui.TEXT, false), 0);
        modeHint = Ui.text(this, "", 12, Ui.SECONDARY, false);
        Ui.below(modeLeft, modeHint, 3);
        modeRow.addView(modeLeft, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
        modeValue = Ui.text(this, "", 14, Ui.ACCENT, true);
        LinearLayout.LayoutParams mvLp = new LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP);
        mvLp.setMarginStart(dp(10));
        mvLp.setMarginEnd(dp(6));
        modeRow.addView(modeValue, mvLp);
        ImageView chevron = new ImageView(this);
        chevron.setImageResource(R.drawable.ic_chevron_right);
        chevron.setColorFilter(CHEVRON_TINT);
        modeRow.addView(chevron, new LinearLayout.LayoutParams(dp(16), dp(16)));
        modeGroup.addView(modeRow, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));

        addWhiteDivider(modeGroup);
        localMonitorSwitch = addSwitchRow(modeGroup, "本机同时监听", "关闭则手机静音、仅发往虚拟麦", checked -> {
            if (!updatingControls) controller.setLocalMonitor(checked);
        });

        addWhiteDivider(modeGroup);
        LinearLayout duckRow = Ui.row(this);
        duckRow.setMinimumHeight(dp(58));
        duckRow.setPadding(dp(16), dp(10), dp(16), dp(10));
        LinearLayout duckCol = Ui.column(this);
        Ui.below(duckCol, Ui.text(this, "放音效时压低真麦", 16, Ui.TEXT, false), 0);
        Ui.below(duckCol, Ui.text(this, "仅「常驻 + 混入真麦」模式生效", 12, Ui.SECONDARY, false), 2);
        duckRow.addView(duckCol, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
        duckMicSwitch = styledSwitch();
        duckMicSwitch.setOnCheckedChangeListener((btn, checked) -> {
            if (!updatingControls) controller.setDuckMicOnSfx(checked);
        });
        duckRow.addView(duckMicSwitch, new LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP));
        duckMicRow = duckRow;
        modeGroup.addView(duckRow, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));

        LinearLayout volGroup = groupBlock(parent, 10);
        addSliderRow(volGroup, "虚拟麦音效音量", controller.sfxGainPercent(), 0, 200, 5,
                value -> value + "%", value -> controller.setSfxGainPercent(value));
        addWhiteDivider(volGroup);
        addSliderRow(volGroup, "真实麦克风音量（仅混入真麦生效）", controller.realMicGainPercent(), 0, 200, 5,
                value -> value + "%", value -> controller.setRealMicGainPercent(value));
    }

    private void buildTestSection(LinearLayout parent, int topGapDp) {
        LinearLayout testGroup = groupBlock(parent, topGapDp);

        String sample = testSound == null ? "测试音效缺失" : "测试音效 · " + testSound.title();
        LinearLayout playRow = createActionRow("发送测试音", sample, Ui.ACCENT, this::startTest);
        playRow.setEnabled(testSound != null);
        playTestRow = playRow;
        testGroup.addView(playRow, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));

        addWhiteDivider(testGroup);
        stopTestRow = createActionRow("停止测试音", "", Ui.TEXT, this::endTest);
        testGroup.addView(stopTestRow, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));

        addWhiteDivider(testGroup);
        LinearLayout statusRow = Ui.column(this);
        statusRow.setPadding(dp(16), dp(12), dp(16), dp(12));
        Ui.below(statusRow, Ui.text(this, "测试说明", 14, Ui.TEXT, false), 0);
        testStatus = Ui.text(this, "先开启虚拟麦克风，再打开微信/QQ录音或游戏开麦即可验证。", 13, Ui.SECONDARY, false);
        testStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        Ui.below(statusRow, testStatus, 4);
        testGroup.addView(statusRow, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));

        addWhiteDivider(testGroup);
        LinearLayout inputRow = Ui.column(this);
        inputRow.setPadding(dp(16), dp(12), dp(16), dp(12));
        Ui.below(inputRow, Ui.text(this, "系统录音设备", 14, Ui.TEXT, false), 0);
        inputs = Ui.text(this, "", 13, Ui.SECONDARY, false);
        Ui.below(inputRow, inputs, 4);
        testGroup.addView(inputRow, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));

        LinearLayout diagGroup = groupBlock(parent, 10);
        LinearLayout diagBox = Ui.column(this);
        diagBox.setPadding(dp(16), dp(12), dp(16), dp(14));
        Ui.below(diagBox, Ui.text(this, "远端服务诊断", 14, Ui.TEXT, true), 0);
        diagnostics = Ui.text(this, "", 12, Ui.SECONDARY, false);
        diagnostics.setLineSpacing(dp(2), 1.0f);
        Ui.below(diagBox, diagnostics, 6);
        diagGroup.addView(diagBox, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));
    }

    private TextView addInfoRow(LinearLayout group, String label, String initialValue) {
        LinearLayout row = Ui.row(this);
        row.setMinimumHeight(dp(52));
        row.setPadding(dp(16), dp(12), dp(16), dp(12));
        row.addView(Ui.text(this, label, 16, Ui.TEXT, false),
                new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
        TextView value = Ui.text(this, initialValue, 14, Ui.SECONDARY, false);
        value.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams valLp = new LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP);
        valLp.setMarginStart(dp(12));
        row.addView(value, valLp);
        group.addView(row, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));
        return value;
    }

    private LinearLayout createActionRow(String label, String value, int labelColor, Runnable onClick) {
        LinearLayout row = Ui.row(this);
        row.setMinimumHeight(dp(54));
        row.setPadding(dp(16), dp(12), dp(14), dp(12));
        row.setClickable(true);
        row.setFocusable(true);
        row.setBackground(new RippleDrawable(
                ColorStateList.valueOf(0x288de4a8),
                new ColorDrawable(ROW_BG),
                null));
        row.setOnClickListener(view -> onClick.run());

        row.addView(Ui.text(this, label, 16, labelColor, false),
                new LinearLayout.LayoutParams(0, Ui.WRAP, 1));

        TextView rightText = Ui.text(this, value, 13, Ui.SECONDARY, false);
        LinearLayout.LayoutParams valueLp = new LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP);
        valueLp.setMarginStart(dp(8));
        valueLp.setMarginEnd(dp(6));
        row.addView(rightText, valueLp);

        ImageView chevron = new ImageView(this);
        chevron.setImageResource(R.drawable.ic_chevron_right);
        chevron.setColorFilter(CHEVRON_TINT);
        row.addView(chevron, new LinearLayout.LayoutParams(dp(16), dp(16)));
        return row;
    }

    private Switch addSwitchRow(LinearLayout group, String label, String subtitle,
            java.util.function.Consumer<Boolean> onToggle) {
        LinearLayout row = Ui.row(this);
        row.setMinimumHeight(dp(58));
        row.setPadding(dp(16), dp(10), dp(16), dp(10));
        LinearLayout col = Ui.column(this);
        Ui.below(col, Ui.text(this, label, 16, Ui.TEXT, false), 0);
        if (subtitle != null && !subtitle.isEmpty()) {
            Ui.below(col, Ui.text(this, subtitle, 12, Ui.SECONDARY, false), 2);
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
        LinearLayout row = Ui.column(this);
        row.setPadding(dp(16), dp(12), dp(16), dp(8));

        LinearLayout header = Ui.row(this);
        header.addView(Ui.text(this, label, 15, Ui.TEXT, false),
                new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
        TextView amount = Ui.text(this, format.apply(current), 14, Ui.ACCENT, true);
        header.addView(amount);
        Ui.below(row, header, 0);

        SeekBar bar = new SeekBar(this);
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
        Switch sw = new Switch(this);
        sw.setMinHeight(dp(44));
        int[][] states = new int[][] {
                new int[] {android.R.attr.state_checked},
                new int[] {}
        };
        sw.setThumbTintList(new ColorStateList(states, new int[] {Ui.ACCENT, 0xffd0d0d0}));
        sw.setTrackTintList(new ColorStateList(states, new int[] {0x668de4a8, 0xff444444}));
        return sw;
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
        new AlertDialog.Builder(this)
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
        new AlertDialog.Builder(this)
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
        refreshShizuku();
        refreshModes();
        refreshInputs();
        refreshDiagnostics();
        showTestStatus(testPlayback != null ? "正在播放测试音…" : "是否收到音效，以录音回听或队友听感为准。");

        main.removeCallbacks(pollTask);
        if (diagnostics != null && controller.isActive()) {
            main.postDelayed(pollTask, 1000);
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

        if (openShizukuLabel != null) {
            openShizukuLabel.setText(info == null ? "下载 Shizuku" : "打开 Shizuku");
        }
        if (grantRow != null) {
            boolean canGrant = running && !granted;
            grantRow.setEnabled(canGrant);
            grantRow.setAlpha(canGrant ? 1f : 0.46f);
            if (grantRowValue != null) grantRowValue.setText(granted ? "已授权" : "");
        }
        if (stopShizukuRow != null) {
            boolean canStop = running && granted;
            stopShizukuRow.setEnabled(canStop);
            stopShizukuRow.setAlpha(canStop ? 1f : 0.46f);
        }
    }

    private void refreshModes() {
        if (modeValue == null) return;
        int mode = controller.mode();
        int idx = 0;
        for (int i = 0; i < MODE_VALUES.length; i++) {
            if (MODE_VALUES[i] == mode) {
                idx = i;
                break;
            }
        }
        modeValue.setText(MODE_SHORT[idx]);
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
        Intent launch = getPackageManager().getLaunchIntentForPackage(VirtualMicController.SHIZUKU_PACKAGE);
        if (launch == null) toast("系统找不到 Shizuku 启动入口");
        else open(launch, "无法打开 Shizuku");
    }

    private void startTest() {
        if (testSound == null) return;
        if (testPlayback != null) testPlayback.stop();
        testPlayback = SoundPlayer.playTest(this, testSound, () -> {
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
        if (stopTestRow != null) {
            boolean active = testPlayback != null;
            stopTestRow.setEnabled(active);
            stopTestRow.setAlpha(active ? 1f : 0.46f);
        }
        if (testStatus != null) testStatus.setText(message);
    }

    private void open(Intent intent, String failure) {
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException e) {
            toast(failure);
        }
    }

    private int dp(float value) {
        return Ui.dp(this, value);
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }
}
