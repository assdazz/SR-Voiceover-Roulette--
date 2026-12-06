package com.srvr.mobile;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Insets;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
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

import java.util.function.IntConsumer;
import java.util.function.IntFunction;

public final class SettingsActivity extends Activity {
    static final String EXTRA_SECTION = "com.srvr.mobile.SETTINGS_SECTION";
    static final String SECTION_OVERLAY = "overlay";
    static final String SECTION_TRIGGER = "trigger";
    static final String SECTION_GESTURES = "gestures";
    static final String SECTION_PLAYBACK = "playback";

    private static final int OVERLAY_PERMISSION = 21;
    private static final int TRIGGER_OVERLAY_PERMISSION = 22;
    private static final int NOTIFICATION_PERMISSION = 23;
    private static final int ROW_BG = 0xff1b1b1b;
    private static final int WHITE_DIVIDER = 0x33ffffff;
    private static final int CHEVRON_TINT = 0xff666666;

    private SoundLibrary library;
    private String section;
    private ScrollView scroll;
    private Switch overlaySwitch;
    private TextView overlayStatus;
    private Switch triggerSwitch;
    private TextView triggerStatus;
    private TextView triggerCountValue;
    private Switch triggerPassthroughSwitch;
    private Switch triggerMarkersSwitch;
    private TextView tapActionValue;
    private boolean updatingSwitch;
    private boolean pendingOverlayPermission;
    private boolean pendingPositionEdit;
    private boolean pendingTriggerStart;
    private boolean overlayPermissionReturned;

    private final BroadcastReceiver overlayChanged = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            refreshOverlayStatus();
            refreshTriggerStatus();
        }
    };

    private final SharedPreferences.OnSharedPreferenceChangeListener settingsChanged = (prefs, key) -> {
        if (FloatingSettings.TAP_ACTION.equals(key)) {
            refreshOverlayStatus();
            if (tapActionValue != null) tapActionValue.setText(library.floating.tapAction().label);
        } else if (TriggerPoints.KEY.equals(key) || TriggerPoints.KEY_ENABLED.equals(key)
                || TriggerPoints.KEY_PASSTHROUGH.equals(key) || TriggerPoints.KEY_SHOW_MARKERS.equals(key)) {
            refreshTriggerStatus();
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        library = SoundLibrary.get(this);
        section = getIntent() != null ? getIntent().getStringExtra(EXTRA_SECTION) : null;
        setVolumeControlStream(android.media.AudioManager.STREAM_MUSIC);
        if (state != null) {
            pendingOverlayPermission = state.getBoolean("pendingOverlayPermission");
            pendingPositionEdit = state.getBoolean("pendingPositionEdit");
            pendingTriggerStart = state.getBoolean("pendingTriggerStart");
            overlayPermissionReturned = state.getBoolean("overlayPermissionReturned");
        }
        buildSettings();
        if (state != null) scroll.post(() -> scroll.scrollTo(0, state.getInt("settingsScroll")));
        library.preferences.registerOnSharedPreferenceChangeListener(settingsChanged);
        IntentFilter filter = new IntentFilter(OverlayService.STATE_CHANGED);
        filter.addAction(TriggerOverlayService.STATE_CHANGED);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(overlayChanged, filter, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(overlayChanged, filter);
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putBoolean("pendingOverlayPermission", pendingOverlayPermission);
        state.putBoolean("pendingPositionEdit", pendingPositionEdit);
        state.putBoolean("pendingTriggerStart", pendingTriggerStart);
        state.putBoolean("overlayPermissionReturned", overlayPermissionReturned);
        state.putInt("settingsScroll", scroll.getScrollY());
        super.onSaveInstanceState(state);
    }

    @Override protected void onResume() {
        super.onResume();
        if (overlayPermissionReturned && pendingOverlayPermission) {
            pendingOverlayPermission = false;
            overlayPermissionReturned = false;
            boolean editPosition = pendingPositionEdit;
            boolean startTrigger = pendingTriggerStart;
            pendingPositionEdit = false;
            pendingTriggerStart = false;
            if (Settings.canDrawOverlays(this)) {
                if (startTrigger) startTriggerOverlay();
                else startOverlay(editPosition);
            } else {
                toast("需要允许在其他应用上层显示权限");
            }
        }
        refreshOverlayStatus();
        refreshTriggerStatus();
    }

    @Override protected void onDestroy() {
        unregisterReceiver(overlayChanged);
        library.preferences.unregisterOnSharedPreferenceChangeListener(settingsChanged);
        super.onDestroy();
    }

    private String pageTitle() {
        if (SECTION_OVERLAY.equals(section)) return "悬浮窗";
        if (SECTION_TRIGGER.equals(section)) return "固定触发热区";
        if (SECTION_GESTURES.equals(section)) return "手势";
        if (SECTION_PLAYBACK.equals(section)) return "播放";
        return "设置";
    }

    private void buildSettings() {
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
        scroll = new ScrollView(this) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                int maxW = Math.min(MeasureSpec.getSize(widthSpec), dp(560));
                super.onMeasure(MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.EXACTLY), heightSpec);
            }
        };
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout sections = Ui.column(this);
        sections.setPadding(0, dp(10), 0, dp(24));
        scroll.addView(sections, new ScrollView.LayoutParams(Ui.MATCH, Ui.WRAP));
        contentHost.addView(scroll, new FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH, Gravity.CENTER_HORIZONTAL));
        root.addView(contentHost, new LinearLayout.LayoutParams(Ui.MATCH, 0, 1));

        if (SECTION_OVERLAY.equals(section)) {
            buildOverlay(groupBlock(sections, 0));
        } else if (SECTION_TRIGGER.equals(section)) {
            buildTrigger(groupBlock(sections, 0));
        } else if (SECTION_GESTURES.equals(section)) {
            buildGestures(groupBlock(sections, 0));
        } else if (SECTION_PLAYBACK.equals(section)) {
            buildPlayback(groupBlock(sections, 0));
        } else {
            buildOverlay(groupBlock(sections, 0));
            buildTrigger(groupBlock(sections, 10));
            buildGestures(groupBlock(sections, 10));
            buildPlayback(groupBlock(sections, 10));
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

    private void buildOverlay(LinearLayout group) {
        FloatingSettings floating = library.floating;

        // Row 1: 跨应用悬浮窗开关
        LinearLayout toggleRow = Ui.row(this);
        toggleRow.setMinimumHeight(dp(58));
        toggleRow.setPadding(dp(16), dp(10), dp(16), dp(10));
        LinearLayout statusCol = Ui.column(this);
        Ui.below(statusCol, Ui.text(this, "跨应用悬浮窗", 16, Ui.TEXT, false), 0);
        overlayStatus = Ui.text(this, "", 13, Ui.SECONDARY, false);
        overlayStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        Ui.below(statusCol, overlayStatus, 2);
        toggleRow.addView(statusCol, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
        overlaySwitch = styledSwitch();
        overlaySwitch.setContentDescription("跨应用悬浮窗开关");
        overlaySwitch.setOnCheckedChangeListener((buttonView, checked) -> {
            if (updatingSwitch) return;
            if (checked) requestOverlay(false);
            else stopService(new Intent(this, OverlayService.class));
        });
        toggleRow.addView(overlaySwitch, new LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP));
        group.addView(toggleRow, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));
        refreshOverlayStatus();

        // Row 2: 调整悬浮窗位置
        addWhiteDivider(group);
        addActionRow(group, "调整悬浮窗位置", "", () -> requestOverlay(true));

        // Row 3: 锁定悬浮窗位置
        addWhiteDivider(group);
        LinearLayout lockRow = Ui.row(this);
        lockRow.setMinimumHeight(dp(54));
        lockRow.setPadding(dp(16), dp(8), dp(16), dp(8));
        lockRow.addView(Ui.text(this, "锁定悬浮窗位置", 16, Ui.TEXT, false),
                new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
        Switch locked = styledSwitch();
        locked.setContentDescription("锁定悬浮窗位置");
        locked.setChecked(floating.locked());
        locked.setOnCheckedChangeListener((view, checked) -> floating.setLocked(checked));
        lockRow.addView(locked, new LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP));
        group.addView(lockRow, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));

        // Row 4: 悬浮按钮大小
        addWhiteDivider(group);
        addSliderRow(group, "悬浮按钮大小", floating.buttonSize(), FloatingSettings.MIN_BUTTON_SIZE_DP,
                FloatingSettings.MAX_BUTTON_SIZE_DP, 2, value -> value + " dp", floating::saveButtonSize);

        // Row 5: 悬浮按钮透明度
        addWhiteDivider(group);
        addSliderRow(group, "悬浮按钮透明度", floating.transparency(), 0, FloatingSettings.MAX_TRANSPARENCY,
                5, value -> value + "%", floating::saveTransparency);
    }

    private void buildTrigger(LinearLayout group) {
        // Row 1: 开启/关闭固定触发热区
        LinearLayout toggleRow = Ui.row(this);
        toggleRow.setMinimumHeight(dp(58));
        toggleRow.setPadding(dp(16), dp(10), dp(16), dp(10));
        LinearLayout statusCol = Ui.column(this);
        Ui.below(statusCol, Ui.text(this, "开启固定触发热区", 16, Ui.TEXT, false), 0);
        triggerStatus = Ui.text(this, "", 13, Ui.SECONDARY, false);
        triggerStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        Ui.below(statusCol, triggerStatus, 2);
        toggleRow.addView(statusCol, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
        triggerSwitch = styledSwitch();
        triggerSwitch.setContentDescription("开启或关闭固定触发热区");
        triggerSwitch.setOnCheckedChangeListener((buttonView, checked) -> {
            if (updatingSwitch) return;
            if (checked) {
                requestTriggerOverlay();
            } else {
                library.triggerPoints.setEnabled(false);
                stopService(new Intent(this, TriggerOverlayService.class));
                refreshTriggerStatus();
            }
        });
        toggleRow.addView(triggerSwitch, new LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP));
        group.addView(toggleRow, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));

        // Row 2: 编辑触发热区与对齐截图
        addWhiteDivider(group);
        triggerCountValue = addActionRow(group, "编辑触发热区与对齐截图", "", () ->
                startActivity(new Intent(this, TriggerPointActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)));

        // Row 3: Shizuku 零拦截穿透
        addWhiteDivider(group);
        LinearLayout passRow = Ui.row(this);
        passRow.setMinimumHeight(dp(58));
        passRow.setPadding(dp(16), dp(10), dp(16), dp(10));
        LinearLayout passCol = Ui.column(this);
        Ui.below(passCol, Ui.text(this, "Shizuku 零拦截穿透", 16, Ui.TEXT, false), 0);
        Ui.below(passCol, Ui.text(this, "底层直连监听触摸，不阻挡游戏点击", 13, Ui.SECONDARY, false), 2);
        passRow.addView(passCol, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
        triggerPassthroughSwitch = styledSwitch();
        triggerPassthroughSwitch.setOnCheckedChangeListener((view, checked) -> {
            if (updatingSwitch) return;
            library.triggerPoints.setPassthroughEnabled(checked);
            if (checked && VirtualMicController.get(this).isShizukuRunning()
                    && !VirtualMicController.get(this).hasShizukuPermission()) {
                VirtualMicController.get(this).requestShizukuPermission();
            }
        });
        passRow.addView(triggerPassthroughSwitch, new LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP));
        group.addView(passRow, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));

        // Row 4: 游戏中显示热区边框
        addWhiteDivider(group);
        LinearLayout markerRow = Ui.row(this);
        markerRow.setMinimumHeight(dp(58));
        markerRow.setPadding(dp(16), dp(10), dp(16), dp(10));
        LinearLayout markerCol = Ui.column(this);
        Ui.below(markerCol, Ui.text(this, "游戏中显示热区边框", 16, Ui.TEXT, false), 0);
        Ui.below(markerCol, Ui.text(this, "关闭后保持隐形触发（仅穿透模式生效）", 13, Ui.SECONDARY, false), 2);
        markerRow.addView(markerCol, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
        triggerMarkersSwitch = styledSwitch();
        triggerMarkersSwitch.setOnCheckedChangeListener((view, checked) -> {
            if (updatingSwitch) return;
            library.triggerPoints.setShowMarkers(checked);
        });
        markerRow.addView(triggerMarkersSwitch, new LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP));
        group.addView(markerRow, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));

        // Row 5: 链路测试
        addWhiteDivider(group);
        addActionRow(group, "链路测试", "默认「冰冰冰」", () -> TriggerPipelineTester.start(this, false));

        refreshTriggerStatus();
    }

    private void buildGestures(LinearLayout group) {
        FloatingSettings floating = library.floating;

        // Row 1: 长按打开轮盘
        addSliderRow(group, "长按打开轮盘", floating.holdMs(), FloatingSettings.MIN_HOLD_MS,
                FloatingSettings.MAX_HOLD_MS, 10, Ui::seconds, floating::saveHoldMs);

        // Row 2: 轻点悬浮按钮
        addWhiteDivider(group);
        tapActionValue = addActionRow(group, "轻点悬浮按钮", floating.tapAction().label, () -> {
            FloatingSettings.TapAction[] actions = FloatingSettings.TapAction.values();
            String[] labels = new String[actions.length];
            for (int i = 0; i < actions.length; i++) labels[i] = actions[i].label;
            new AlertDialog.Builder(this).setTitle("轻点悬浮按钮")
                    .setSingleChoiceItems(labels, floating.tapAction().ordinal(), (dialog, index) -> {
                        floating.saveTapAction(actions[index]);
                        if (tapActionValue != null) tapActionValue.setText(actions[index].label);
                        dialog.dismiss();
                    }).setNegativeButton("取消", null).show();
        });
    }

    private void buildPlayback(LinearLayout group) {
        PlaybackSettings playback = library.playback;

        // Row 1: 总音量
        addSliderRow(group, "总音量", playback.masterVolume(), 0, PlaybackSettings.MAX_MASTER_VOLUME,
                1, value -> value + "%", value -> {
                    playback.saveMasterVolume(value);
                    SoundPlayer.adjustMasterVolume(this, value);
                });

        // Row 2: 连续触发间隔
        addWhiteDivider(group);
        addSliderRow(group, "连续触发间隔", playback.sequenceMs(), PlaybackSettings.MIN_SEQUENCE_MS,
                PlaybackSettings.MAX_SEQUENCE_MS, 100, Ui::seconds, playback::saveSequenceMs);
    }

    private TextView addActionRow(LinearLayout group, String label, String value, Runnable onClick) {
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

        row.addView(Ui.text(this, label, 16, Ui.TEXT, false),
                new LinearLayout.LayoutParams(0, Ui.WRAP, 1));

        TextView rightText = Ui.text(this, value, 14, Ui.SECONDARY, false);
        LinearLayout.LayoutParams valueLp = new LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP);
        valueLp.setMarginStart(dp(8));
        valueLp.setMarginEnd(dp(6));
        row.addView(rightText, valueLp);

        ImageView chevron = new ImageView(this);
        chevron.setImageResource(R.drawable.ic_chevron_right);
        chevron.setColorFilter(CHEVRON_TINT);
        row.addView(chevron, new LinearLayout.LayoutParams(dp(16), dp(16)));

        group.addView(row, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));
        return rightText;
    }

    private void addSliderRow(LinearLayout group, String label, int current, int min, int max, int step,
            IntFunction<String> format, IntConsumer change) {
        LinearLayout row = Ui.column(this);
        row.setPadding(dp(16), dp(12), dp(16), dp(8));

        LinearLayout header = Ui.row(this);
        header.addView(Ui.text(this, label, 16, Ui.TEXT, false),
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

    private void refreshOverlayStatus() {
        if (overlaySwitch == null || overlayStatus == null) return;
        boolean running = OverlayService.isRunning();
        updatingSwitch = true;
        overlaySwitch.setChecked(running);
        updatingSwitch = false;
        overlayStatus.setText(running ? library.floating.gestureDescription() : "在其他应用中呼出轮盘");
    }

    private void requestOverlay(boolean editPosition) {
        if (Settings.canDrawOverlays(this)) {
            startOverlay(editPosition);
            return;
        }
        refreshOverlayStatus();
        new AlertDialog.Builder(this).setTitle("允许显示悬浮窗")
                .setMessage("在系统设置中找到「SR 音效轮盘」，开启「允许在其他应用上层显示」，然后返回。")
                .setPositiveButton("去设置", (dialog, which) -> openOverlaySettings(editPosition))
                .setNegativeButton("取消", null).show();
    }

    private void openOverlaySettings(boolean editPosition) {
        Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + getPackageName()));
        try {
            pendingOverlayPermission = true;
            pendingPositionEdit = editPosition;
            overlayPermissionReturned = false;
            startActivityForResult(intent, OVERLAY_PERMISSION);
        } catch (ActivityNotFoundException e) {
            pendingOverlayPermission = false;
            pendingPositionEdit = false;
            toast("此设备没有提供悬浮窗权限页面");
        }
    }

    private void refreshTriggerStatus() {
        int boundCount = 0;
        for (TriggerPoints.Point p : library.triggerPoints.all()) {
            if (library.playableById(p.soundId()) != null) boundCount++;
        }
        if (triggerCountValue != null) {
            triggerCountValue.setText(boundCount > 0 ? boundCount + " 个热区" : "未配置");
        }
        boolean running = TriggerOverlayService.isRunning();
        updatingSwitch = true;
        if (triggerSwitch != null) triggerSwitch.setChecked(running);
        if (triggerPassthroughSwitch != null) triggerPassthroughSwitch.setChecked(library.triggerPoints.passthroughEnabled());
        if (triggerMarkersSwitch != null) triggerMarkersSwitch.setChecked(library.triggerPoints.showMarkers());
        updatingSwitch = false;
        if (triggerStatus != null) {
            if (running) {
                triggerStatus.setText(TriggerOverlayService.isDirectPassthroughActive()
                        ? "Shizuku 直连零拦截穿透运行中"
                        : (TriggerOverlayService.isPassthroughActive()
                                ? "Shizuku 零拦截穿透运行中" : "普通悬浮触发区运行中"));
                triggerStatus.setTextColor(Ui.ACCENT);
            } else {
                triggerStatus.setText(boundCount > 0
                        ? "已关闭，开启后在其他应用中触发已配置的热区"
                        : "请先进入下方编辑并绑定热区音效");
                triggerStatus.setTextColor(Ui.SECONDARY);
            }
        }
    }

    private void requestTriggerOverlay() {
        boolean hasBound = false;
        for (TriggerPoints.Point p : library.triggerPoints.all()) {
            if (library.playableById(p.soundId()) != null) {
                hasBound = true;
                break;
            }
        }
        if (!hasBound) {
            refreshTriggerStatus();
            toast("请先进入「编辑触发热区」框选热区并绑定音效");
            return;
        }
        boolean canPassthrough = library.triggerPoints.passthroughEnabled()
                && VirtualMicController.get(this).hasShizukuPermission();
        if (canPassthrough || Settings.canDrawOverlays(this)) {
            startTriggerOverlay();
            return;
        }
        refreshTriggerStatus();
        new AlertDialog.Builder(this).setTitle("允许触发热区显示在其他应用上方")
                .setMessage("在系统设置中找到「SR 音效轮盘」，开启「允许在其他应用上层显示」，然后返回。")
                .setPositiveButton("去设置", (dialog, which) -> openTriggerOverlaySettings())
                .setNegativeButton("取消", null).show();
    }

    private void openTriggerOverlaySettings() {
        Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + getPackageName()));
        try {
            pendingOverlayPermission = true;
            pendingPositionEdit = false;
            pendingTriggerStart = true;
            overlayPermissionReturned = false;
            startActivityForResult(intent, TRIGGER_OVERLAY_PERMISSION);
        } catch (ActivityNotFoundException e) {
            pendingOverlayPermission = false;
            pendingTriggerStart = false;
            toast("此设备没有提供悬浮窗权限页面");
        }
    }

    private void startTriggerOverlay() {
        library.triggerPoints.setEnabled(true);
        try {
            startForegroundService(new Intent(this, TriggerOverlayService.class));
        } catch (IllegalStateException | SecurityException e) {
            toast("无法启动固定触发热区，请在应用内重试");
            refreshTriggerStatus();
            return;
        }
        if (Build.VERSION.SDK_INT >= 33 && !library.preferences.getBoolean("notificationAsked", false)
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            library.preferences.edit().putBoolean("notificationAsked", true).apply();
            requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, NOTIFICATION_PERMISSION);
        }
        refreshTriggerStatus();
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == OVERLAY_PERMISSION || request == TRIGGER_OVERLAY_PERMISSION) {
            overlayPermissionReturned = true;
        }
    }

    private void startOverlay(boolean editPosition) {
        try {
            Intent start = new Intent(this, OverlayService.class);
            if (editPosition) start.setAction(OverlayService.EDIT_POSITION);
            startForegroundService(start);
        } catch (IllegalStateException | SecurityException e) {
            toast("无法启动悬浮窗，请在应用内重试");
            refreshOverlayStatus();
            return;
        }
        if (!editPosition && Build.VERSION.SDK_INT >= 33 && !library.preferences.getBoolean("notificationAsked", false)
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            library.preferences.edit().putBoolean("notificationAsked", true).apply();
            requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, NOTIFICATION_PERMISSION);
        }
    }

    private int dp(float value) {
        return Ui.dp(this, value);
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }
}
