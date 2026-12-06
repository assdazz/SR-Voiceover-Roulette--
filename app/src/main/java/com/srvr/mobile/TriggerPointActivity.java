package com.srvr.mobile;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class TriggerPointActivity extends Activity {
    private static final int OVERLAY_PERMISSION = 41;
    private static final int NOTIFICATION_PERMISSION = 42;
    private static final int PICK_BACKGROUND = 43;
    private static final int NO_SELECTION = -1;
    private static final String BACKGROUND_FILENAME = "trigger_align_bg.img";

    private final Map<Integer, TriggerPointView> pointViews = new HashMap<>();
    private final ExecutorService imageExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "SRVR-TriggerBg");
        t.setDaemon(true);
        return t;
    });
    private SoundLibrary library;
    private ImageView backgroundImage;
    private Bitmap backgroundBitmap;
    private FrameLayout stage;
    private AssistDragView assistDragView;
    private Button backButton;
    private LinearLayout panelDock;
    private LinearLayout panel;
    private EdgeTriangleTab edgeToggleTab;
    private LinearLayout pointOptions;
    private Button toggleOverlayBtn;
    private Button permission;
    private Button pickBackgroundBtn;
    private Button clearBackgroundBtn;
    private CheckBox passthroughBox;
    private CheckBox showMarkersBox;
    private CheckBox assistDragBox;
    private TextView shizukuHint;
    private int selected = NO_SELECTION;
    private float panelCenterX = 0.5f;
    private boolean panelCollapsed;
    private boolean animatingPanel;
    private boolean askedForOverlay;
    private boolean requestedOverlay;
    private boolean updatingChecks;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        library = SoundLibrary.get(this);
        setVolumeControlStream(android.media.AudioManager.STREAM_MUSIC);
        if (state != null) {
            selected = state.getInt("selected", NO_SELECTION);
            panelCenterX = state.getFloat("panelCenterX", 0.5f);
            panelCollapsed = state.getBoolean("panelCollapsed", false);
            askedForOverlay = state.getBoolean("askedForOverlay");
            requestedOverlay = state.getBoolean("requestedOverlay");
        }
        buildStage();
        hideSystemBars();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putInt("selected", selected);
        state.putFloat("panelCenterX", panelCenterX);
        state.putBoolean("panelCollapsed", panelCollapsed);
        state.putBoolean("askedForOverlay", askedForOverlay);
        state.putBoolean("requestedOverlay", requestedOverlay);
        super.onSaveInstanceState(state);
    }

    @Override protected void onStart() {
        super.onStart();
        TriggerOverlayService.setEditing(true);
    }

    @Override protected void onResume() {
        super.onResume();
        renderSelection();
        startOverlayIfAllowed();
    }

    @Override protected void onStop() {
        TriggerOverlayService.setEditing(false);
        startOverlayIfAllowed();
        super.onStop();
    }

    @Override protected void onDestroy() {
        imageExecutor.shutdownNow();
        if (backgroundImage != null) backgroundImage.setImageDrawable(null);
        if (backgroundBitmap != null) {
            backgroundBitmap.recycle();
            backgroundBitmap = null;
        }
        super.onDestroy();
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemBars();
    }

    private void hideSystemBars() {
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController controller = getWindow().getInsetsController();
            if (controller == null) return;
            controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            controller.hide(WindowInsets.Type.systemBars());
        } else {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION);
        }
    }

    private void buildStage() {
        WindowManager.LayoutParams window = getWindow().getAttributes();
        OverlayWindows.allowDisplayCutout(window);
        getWindow().setAttributes(window);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Ui.BG);
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
        }
        // Full-screen screenshot layer spans physical display bounds (0..W, 0..H) so game screenshots align 1:1.
        backgroundImage = new ImageView(this);
        backgroundImage.setScaleType(ImageView.ScaleType.FIT_CENTER);
        backgroundImage.setAlpha(0.85f);
        backgroundImage.setVisibility(View.GONE);
        root.addView(backgroundImage, new FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH));

        stage = new FrameLayout(this);
        FrameLayout.LayoutParams stageParams = new FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH);
        root.addView(stage, stageParams);
        if (Build.VERSION.SDK_INT >= 28) {
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                var cutout = insets.getDisplayCutout();
                FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) stage.getLayoutParams();
                int l = cutout == null ? 0 : cutout.getSafeInsetLeft();
                int t = cutout == null ? 0 : cutout.getSafeInsetTop();
                int r = cutout == null ? 0 : cutout.getSafeInsetRight();
                int b = cutout == null ? 0 : cutout.getSafeInsetBottom();
                if (lp.leftMargin != l || lp.topMargin != t || lp.rightMargin != r || lp.bottomMargin != b) {
                    lp.setMargins(l, t, r, b);
                    stage.setLayoutParams(lp);
                }
                return insets;
            });
        }
        for (TriggerPoints.Point point : library.triggerPoints.all()) addPointView(point);
        stage.setOnClickListener(view -> {
            if (selected != NO_SELECTION) {
                selected = NO_SELECTION;
                renderSelection();
            }
        });

        assistDragView = new AssistDragView(this);
        stage.addView(assistDragView, new FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH));

        backButton = compactButton("返回", false);
        backButton.setPadding(dp(14), dp(4), dp(14), dp(4));
        backButton.setElevation(dp(6));
        backButton.setOnClickListener(view -> finish());
        FrameLayout.LayoutParams backLayout = new FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.TOP | Gravity.LEFT);
        backLayout.setMargins(dp(10), dp(10), 0, 0);
        stage.addView(backButton, backLayout);

        panelDock = Ui.column(this);
        panelDock.setGravity(Gravity.CENTER_HORIZONTAL);
        panelDock.setElevation(dp(8));

        panel = new LinearLayout(this) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                int sh = stage.getHeight();
                if (sh > 0) {
                    int maxH = Math.max(dp(160), sh - dp(44));
                    int mode = MeasureSpec.getMode(heightSpec);
                    int size = MeasureSpec.getSize(heightSpec);
                    if (mode == MeasureSpec.UNSPECIFIED || size > maxH) {
                        heightSpec = MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST);
                    }
                }
                super.onMeasure(widthSpec, heightSpec);
            }
        };
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(10), 0, dp(10), dp(8));
        panel.setBackground(topDockedPanelDrawable());

        LinearLayout headerBar = Ui.row(this);
        headerBar.setGravity(Gravity.CENTER);
        headerBar.setMinimumHeight(dp(42));
        headerBar.setPadding(dp(6), dp(8), dp(6), dp(10));
        TextView leftArrow = Ui.text(this, "←", 13, Ui.ACCENT, true);
        TextView handleText = Ui.text(this, "  按住左右拖动面板  ", 12, Ui.SECONDARY, false);
        TextView rightArrow = Ui.text(this, "→", 13, Ui.ACCENT, true);
        headerBar.addView(leftArrow, new LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP));
        headerBar.addView(handleText, new LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP));
        headerBar.addView(rightArrow, new LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP));
        movePanelHorizontallyWith(headerBar);
        Ui.below(panel, headerBar, 0);

        View headerDivider = new View(this);
        headerDivider.setBackgroundColor(0x22ffffff);
        Ui.below(panel, headerDivider, 0);
        headerDivider.getLayoutParams().height = Math.max(1, dp(1));

        Button create = compactButton("框选一个新的触发热区", true);
        create.setOnClickListener(view -> createPoint());
        Ui.below(panel, create, 6);

        toggleOverlayBtn = compactButton("", false);
        toggleOverlayBtn.setOnClickListener(view -> toggleTriggerOverlay());
        Ui.below(panel, toggleOverlayBtn, 4);

        LinearLayout bgRow = Ui.row(this);
        pickBackgroundBtn = compactButton("放置对齐截图", false);
        pickBackgroundBtn.setOnClickListener(view -> openBackgroundPicker());
        Ui.weighted(bgRow, pickBackgroundBtn, 0);
        clearBackgroundBtn = compactButton("清除", false);
        clearBackgroundBtn.setPadding(dp(12), dp(4), dp(12), dp(4));
        clearBackgroundBtn.setOnClickListener(view -> clearBackground());
        LinearLayout.LayoutParams clearLp = new LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP);
        clearLp.setMarginStart(dp(6));
        bgRow.addView(clearBackgroundBtn, clearLp);
        Button pipelineTestBtn = compactButton("链路测试", false);
        pipelineTestBtn.setTextColor(Ui.ACCENT);
        pipelineTestBtn.setPadding(dp(10), dp(4), dp(10), dp(4));
        pipelineTestBtn.setOnClickListener(view -> TriggerPipelineTester.start(this, true));
        LinearLayout.LayoutParams testLp = new LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP);
        testLp.setMarginStart(dp(6));
        bgRow.addView(pipelineTestBtn, testLp);
        Ui.below(panel, bgRow, 4);

        permission = compactButton("允许跨应用显示边框", false);
        permission.setOnClickListener(view -> requestPermission());
        Ui.below(panel, permission, 4);

        ScrollView optionsScroll = new ScrollView(this);
        optionsScroll.setVerticalScrollBarEnabled(false);
        LinearLayout scrollInner = Ui.column(this);

        passthroughBox = makeCheckBox("Shizuku 零拦截穿透（不挡游戏触摸）");
        passthroughBox.setOnCheckedChangeListener((btn, checked) -> {
            if (updatingChecks) return;
            library.triggerPoints.setPassthroughEnabled(checked);
            if (checked && VirtualMicController.get(this).isShizukuRunning()
                    && !VirtualMicController.get(this).hasShizukuPermission()) {
                VirtualMicController.get(this).requestShizukuPermission();
            }
            renderSelection();
        });
        Ui.below(scrollInner, passthroughBox, 2);

        showMarkersBox = makeCheckBox("游戏中显示热区边框（取消则隐形）");
        showMarkersBox.setOnCheckedChangeListener((btn, checked) -> {
            if (updatingChecks) return;
            library.triggerPoints.setShowMarkers(checked);
            renderSelection();
        });
        Ui.below(scrollInner, showMarkersBox, 0);

        assistDragBox = makeCheckBox("辅助拖动球（选中热区时出现）");
        assistDragBox.setOnCheckedChangeListener((btn, checked) -> {
            if (updatingChecks) return;
            library.triggerPoints.setAssistDragEnabled(checked);
            syncAssistDrag();
        });
        Ui.below(scrollInner, assistDragBox, 0);

        shizukuHint = Ui.text(this, "", 11, Ui.SECONDARY, false);
        Ui.below(scrollInner, shizukuHint, 2);

        pointOptions = Ui.column(this);
        Ui.below(scrollInner, pointOptions, 6);

        optionsScroll.addView(scrollInner, new ScrollView.LayoutParams(Ui.MATCH, Ui.WRAP));
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP, 1f);
        scrollLp.topMargin = dp(4);
        panel.addView(optionsScroll, scrollLp);

        panelDock.addView(panel, new LinearLayout.LayoutParams(dp(276), Ui.WRAP));

        edgeToggleTab = new EdgeTriangleTab(this);
        edgeToggleTab.setCollapsed(panelCollapsed);
        attachEdgeTabGesture(edgeToggleTab);
        LinearLayout.LayoutParams tabLp = new LinearLayout.LayoutParams(dp(84), dp(30));
        tabLp.topMargin = -Math.max(1, dp(1));
        panelDock.addView(edgeToggleTab, tabLp);

        if (panelCollapsed) {
            panel.setVisibility(View.GONE);
        }

        stage.addView(panelDock, anchored(Ui.WRAP, Ui.WRAP));
        panelDock.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) ->
                positionPanel());
        stage.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) ->
                positionStage());
        renderSelection();
        loadSavedBackground();
        setContentView(root);
        root.requestApplyInsets();
    }

    private File backgroundFile() {
        return new File(getFilesDir(), BACKGROUND_FILENAME);
    }

    private void openBackgroundPicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("image/*");
        try {
            startActivityForResult(intent, PICK_BACKGROUND);
        } catch (ActivityNotFoundException e) {
            toast("无法打开系统相册/文件选择器");
        }
    }

    private void clearBackground() {
        File file = backgroundFile();
        if (file.exists()) file.delete();
        applyBackgroundBitmap(null);
        toast("已清除对齐背景图");
    }

    private void loadSavedBackground() {
        File file = backgroundFile();
        updateBackgroundButtons(file.isFile());
        if (!file.isFile()) return;
        imageExecutor.execute(() -> {
            Bitmap bmp = decodeScaledBitmap(file);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    if (bmp != null) bmp.recycle();
                    return;
                }
                applyBackgroundBitmap(bmp);
            });
        });
    }

    private void importBackgroundUri(Uri uri) {
        imageExecutor.execute(() -> {
            File target = backgroundFile();
            File tmp = new File(getFilesDir(), BACKGROUND_FILENAME + ".tmp");
            try (InputStream in = getContentResolver().openInputStream(uri);
                 FileOutputStream out = new FileOutputStream(tmp)) {
                if (in == null) throw new IOException("无法读取所选图片");
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) >= 0) {
                    if (n > 0) out.write(buf, 0, n);
                }
            } catch (IOException | SecurityException e) {
                if (tmp.exists()) tmp.delete();
                runOnUiThread(() -> toast("导入背景图失败：" + e.getMessage()));
                return;
            }
            if (target.exists()) target.delete();
            if (!tmp.renameTo(target)) {
                tmp.delete();
                runOnUiThread(() -> toast("保存背景图失败"));
                return;
            }
            Bitmap bmp = decodeScaledBitmap(target);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    if (bmp != null) bmp.recycle();
                    return;
                }
                if (bmp == null) {
                    target.delete();
                    applyBackgroundBitmap(null);
                    toast("无法解析该图片格式");
                } else {
                    applyBackgroundBitmap(bmp);
                    toast("已设置对齐背景图");
                }
            });
        });
    }

    private Bitmap decodeScaledBitmap(File file) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
            int maxDim = Math.max(getResources().getDisplayMetrics().widthPixels,
                    getResources().getDisplayMetrics().heightPixels);
            int limit = Math.max(1920, maxDim);
            int sample = 1;
            while (bounds.outWidth / (sample * 2) >= limit || bounds.outHeight / (sample * 2) >= limit) {
                sample *= 2;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            return BitmapFactory.decodeFile(file.getAbsolutePath(), opts);
        } catch (Throwable t) {
            return null;
        }
    }

    private void applyBackgroundBitmap(Bitmap bmp) {
        Bitmap old = backgroundBitmap;
        backgroundBitmap = bmp;
        if (backgroundImage != null) {
            backgroundImage.setImageBitmap(bmp);
            backgroundImage.setVisibility(bmp != null ? View.VISIBLE : View.GONE);
        }
        if (old != null && old != bmp) old.recycle();
        updateBackgroundButtons(bmp != null);
    }

    private void updateBackgroundButtons(boolean hasBackground) {
        if (pickBackgroundBtn != null) {
            pickBackgroundBtn.setText(hasBackground ? "更换对齐截图" : "放置对齐截图");
        }
        if (clearBackgroundBtn != null) {
            clearBackgroundBtn.setVisibility(hasBackground ? View.VISIBLE : View.GONE);
        }
    }

    private CheckBox makeCheckBox(String label) {
        CheckBox box = new CheckBox(this);
        box.setText(label);
        box.setTextSize(11.5f);
        box.setTextColor(Ui.TEXT);
        box.setButtonTintList(ColorStateList.valueOf(Ui.ACCENT));
        box.setMinHeight(dp(28));
        box.setMinimumHeight(dp(28));
        return box;
    }

    private Button compactButton(String label, boolean accent) {
        Button btn = new Button(this);
        btn.setText(label);
        btn.setAllCaps(false);
        btn.setTextSize(11.5f);
        btn.setTextColor(accent ? 0xff0d1117 : Ui.TEXT);
        btn.setGravity(Gravity.CENTER);
        btn.setSingleLine(true);
        btn.setEllipsize(android.text.TextUtils.TruncateAt.END);
        btn.setMinHeight(dp(30));
        btn.setMinimumHeight(dp(30));
        btn.setMinWidth(0);
        btn.setMinimumWidth(0);
        btn.setPadding(dp(8), dp(4), dp(8), dp(4));
        btn.setStateListAnimator(null);
        btn.setBackground(new RippleDrawable(
                ColorStateList.valueOf(accent ? 0x330d1117 : 0x288de4a8),
                Ui.shape(this, accent ? Ui.ACCENT : Ui.CONTROL, 8, accent ? 0 : Ui.LINE),
                null));
        return btn;
    }

    private Button compactDangerButton(String label) {
        Button btn = compactButton(label, false);
        btn.setTextColor(0xffff6b6b);
        btn.setBackground(new RippleDrawable(
                ColorStateList.valueOf(0x33ff6b6b),
                Ui.shape(this, 0xff2e1818, 8, 0xff8f3333),
                null));
        return btn;
    }

    private void createPoint() {
        TriggerPoints.Point point = library.triggerPoints.create();
        addPointView(point);
        positionPoint(point, pointViews.get(point.number()));
        select(point.number());
        if (Settings.canDrawOverlays(this)) startOverlayIfAllowed();
        else if (!askedForOverlay && library.triggerPoints.showMarkers()) requestPermission();
    }

    private void addPointView(TriggerPoints.Point point) {
        int number = point.number();
        TriggerPointView view = new TriggerPointView(this, number);
        view.setOnClickListener(button -> select(number));
        attachZoneGesture(view, number);
        pointViews.put(number, view);
        int insertIndex = assistDragView == null ? -1 : stage.indexOfChild(assistDragView);
        if (insertIndex >= 0) {
            stage.addView(view, insertIndex, anchored(dp(90), dp(90)));
        } else {
            stage.addView(view, anchored(dp(90), dp(90)));
        }
    }

    private void select(int number) {
        if (selected == number) return;
        selected = number;
        renderSelection();
    }

    private void renderSelection() {
        updatingChecks = true;
        boolean passthrough = library.triggerPoints.passthroughEnabled();
        passthroughBox.setChecked(passthrough);
        showMarkersBox.setChecked(library.triggerPoints.showMarkers());
        showMarkersBox.setEnabled(passthrough);
        showMarkersBox.setAlpha(passthrough ? 1f : 0.46f);
        if (assistDragBox != null) {
            assistDragBox.setChecked(library.triggerPoints.assistDragEnabled());
        }
        updatingChecks = false;

        VirtualMicController vmic = VirtualMicController.get(this);
        if (passthrough) {
            if (vmic.hasShizukuPermission()) {
                shizukuHint.setText("Shizuku 已就绪：退出后热区不阻挡任何游戏操作。");
                shizukuHint.setTextColor(Ui.ACCENT);
            } else if (vmic.isShizukuRunning()) {
                shizukuHint.setText("Shizuku 运行中但未授权，请先授权（或去麦克风页授权）。");
                shizukuHint.setTextColor(0xffffd27d);
            } else {
                shizukuHint.setText("未检测到 Shizuku，退出后将自动回退为普通悬浮窗。");
                shizukuHint.setTextColor(0xffff9b9b);
            }
        } else {
            shizukuHint.setText("当前为普通实体悬浮窗模式（框内触摸由本应用拦截）。");
            shizukuHint.setTextColor(Ui.SECONDARY);
        }

        for (Map.Entry<Integer, TriggerPointView> entry : pointViews.entrySet()) {
            int num = entry.getKey();
            TriggerPointView view = entry.getValue();
            TriggerPoints.Point pt = library.triggerPoints.find(num);
            Playable bound = pt == null ? null : library.playableById(pt.soundId());
            view.setLabel(bound == null ? null : bound.title());
            view.setHighlighted(num == selected);
            view.setShowResizeHandle(pt != null && !pt.locked());
        }
        updatePermissionButton();
        syncAssistDrag();
        pointOptions.removeAllViews();
        TriggerPoints.Point point = library.triggerPoints.find(selected);
        if (point == null) return;
        Ui.below(pointOptions, Ui.text(this, "热区 " + selected, 13, Ui.TEXT, true), 0);

        Playable sound = library.playableById(point.soundId());

        LinearLayout lockBindRow = Ui.row(this);
        Button lock = compactButton(point.locked() ? "解锁热区位置" : "固定热区位置", false);
        if (point.locked()) {
            lock.setTextColor(Ui.ACCENT);
            lock.setBackground(new RippleDrawable(
                    ColorStateList.valueOf(0x288de4a8),
                    Ui.shape(this, 0xff1b2b22, 8, 0xff3b6e50),
                    null));
        }
        lock.setOnClickListener(view -> {
            library.triggerPoints.update(point.number(), value -> value.lock(!value.locked()));
            renderSelection();
        });
        Ui.weighted(lockBindRow, lock, 0);

        Button bind = compactButton(sound == null ? "选择音效 ▾" : sound.title() + " ▾", false);
        bind.setContentDescription(sound == null ? "选择音效" : "切换音效，当前 " + sound.title());
        bind.setOnClickListener(view -> chooseSound(point));
        Ui.weighted(lockBindRow, bind, 6);
        Ui.below(pointOptions, lockBindRow, 4);

        if (!point.locked()) {
            int wPct = Math.round(point.width() * 100);
            int hPct = Math.round(point.height() * 100);
            Ui.slider(pointOptions, "热区宽度", wPct, 4, 60, 1, value -> value + "%", value -> {
                library.triggerPoints.update(point.number(), saved -> saved.resize(value / 100f, saved.height()));
                TriggerPoints.Point updated = library.triggerPoints.find(point.number());
                if (updated != null) positionPoint(updated, pointViews.get(point.number()));
            });
            Ui.slider(pointOptions, "热区高度", hPct, 4, 60, 1, value -> value + "%", value -> {
                library.triggerPoints.update(point.number(), saved -> saved.resize(saved.width(), value / 100f));
                TriggerPoints.Point updated = library.triggerPoints.find(point.number());
                if (updated != null) positionPoint(updated, pointViews.get(point.number()));
            });
        }

        LinearLayout actionRow = Ui.row(this);
        Button effects = compactButton("调整音效参数", false);
        effects.setEnabled(sound != null);
        effects.setAlpha(sound != null ? 1f : 0.45f);
        effects.setOnClickListener(view -> editEffects(point, sound));
        Ui.weighted(actionRow, effects, 0);

        Button delete = compactDangerButton("删除热区");
        delete.setOnClickListener(view -> confirmDelete(point.number()));
        Ui.weighted(actionRow, delete, 6);
        Ui.below(pointOptions, actionRow, 4);
    }

    private void chooseSound(TriggerPoints.Point point) {
        List<Playable> sounds = library.playables();
        String[] choices = new String[sounds.size() + 1];
        choices[0] = "清除音效绑定";
        int checked = 0;
        for (int i = 0; i < sounds.size(); i++) {
            Playable item = sounds.get(i);
            choices[i + 1] = item instanceof SoundLibrary.Sound sound
                    ? sound.title() + " · " + sound.format() : item.title() + " · 播放集";
            if (item.id().equals(point.soundId())) checked = i + 1;
        }
        new AlertDialog.Builder(this).setTitle("选择热区音效")
                .setSingleChoiceItems(choices, checked, (dialog, which) -> {
                    Playable item = which == 0 ? null : sounds.get(which - 1);
                    String soundId = item == null ? "" : item.id();
                    if (!soundId.equals(point.soundId())) {
                        SoundSettings settings = item instanceof SoundLibrary.Sound sound
                                ? library.settings(sound) : new SoundSettings();
                        library.triggerPoints.update(point.number(), value -> value.bind(soundId, settings));
                        SoundPlayer.resetPointSequence(point.number());
                    }
                    dialog.dismiss();
                    renderSelection();
                }).setNegativeButton("取消", null).show();
    }

    private void editEffects(TriggerPoints.Point point, Playable item) {
        if (item instanceof SoundSet set) {
            startActivity(new Intent(this, SoundSetActivity.class).putExtra(SoundSetActivity.SET_ID, set.id()));
            return;
        }
        SoundSettings settings = point.settings();
        int number = point.number();
        SoundSettingsPanel.Actions actions = new SoundSettingsPanel.Actions(
                value -> library.triggerPoints.update(number, saved -> saved.bind(item.id(), value)),
                () -> SoundPlayer.resetPointSequence(number),
                () -> SoundPlayer.playPoint(this, point.bind(item.id(), settings), item),
                volume -> SoundPlayer.adjustPointVolume(this, number, volume));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(new SoundSettingsPanel(this, library, item.title() + " · 参数", settings, actions, true),
                new ScrollView.LayoutParams(Ui.MATCH, Ui.WRAP));
        new AlertDialog.Builder(this).setTitle("热区 " + number).setView(scroll)
                .setPositiveButton("完成", null).show();
    }

    private void confirmDelete(int number) {
        new AlertDialog.Builder(this).setTitle("删除热区 " + number + "？")
                .setPositiveButton("删除", (dialog, which) -> {
                    library.triggerPoints.remove(number);
                    stage.removeView(pointViews.remove(number));
                    SoundPlayer.discardPoint(number);
                    if (selected == number) selected = NO_SELECTION;
                    renderSelection();
                }).setNegativeButton("取消", null).show();
    }

    private GradientDrawable topDockedPanelDrawable() {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(0xf01b1b1b);
        float r = dp(12);
        drawable.setCornerRadii(new float[] {0f, 0f, 0f, 0f, r, r, r, r});
        drawable.setStroke(Math.max(1, dp(1)), Ui.LINE);
        return drawable;
    }

    private void setPanelCollapsed(boolean collapsed, boolean animate) {
        if (panelCollapsed == collapsed && !animatingPanel) return;
        panelDock.animate().cancel();
        panelCollapsed = collapsed;
        edgeToggleTab.setCollapsed(collapsed);
        if (!animate || stage.getHeight() <= 0) {
            animatingPanel = false;
            panel.setVisibility(collapsed ? View.GONE : View.VISIBLE);
            panelDock.setTranslationY(0f);
            positionPanel();
            return;
        }
        if (collapsed) {
            int bodyHeight = panel.getHeight();
            if (bodyHeight <= 0) {
                animatingPanel = false;
                panel.setVisibility(View.GONE);
                panelDock.setTranslationY(0f);
                positionPanel();
                return;
            }
            animatingPanel = true;
            panelDock.animate()
                    .translationY(-bodyHeight)
                    .setDuration(190)
                    .setInterpolator(new DecelerateInterpolator())
                    .withEndAction(() -> {
                        animatingPanel = false;
                        panel.setVisibility(View.GONE);
                        panelDock.setTranslationY(0f);
                        panelDock.post(this::positionPanel);
                    })
                    .start();
        } else {
            animatingPanel = true;
            panel.setVisibility(View.VISIBLE);
            panelDock.post(() -> {
                positionPanel();
                int bodyHeight = panel.getHeight();
                if (bodyHeight <= 0) {
                    animatingPanel = false;
                    panelDock.setTranslationY(0f);
                    return;
                }
                panelDock.setTranslationY(-bodyHeight);
                panelDock.animate()
                        .translationY(0f)
                        .setDuration(210)
                        .setInterpolator(new DecelerateInterpolator())
                        .withEndAction(() -> {
                            animatingPanel = false;
                            panelDock.setTranslationY(0f);
                            positionPanel();
                        })
                        .start();
            });
        }
    }

    private void positionStage() {
        for (TriggerPoints.Point point : library.triggerPoints.all()) positionPoint(point, pointViews.get(point.number()));
        LinearLayout.LayoutParams layout = (LinearLayout.LayoutParams) panel.getLayoutParams();
        int width = Math.min(dp(276), Math.max(dp(200), stage.getWidth() - dp(16)));
        if (width > 0 && layout.width != width) {
            layout.width = width;
            panel.setLayoutParams(layout);
        }
        positionPanel();
        syncAssistDrag();
    }

    private void positionPanel() {
        int sw = stage.getWidth();
        int pw = panelDock.getWidth();
        if (sw <= 0 || pw <= 0) return;
        float desiredX = panelCenterX * sw - pw / 2f;
        panelDock.setTranslationX(confine(desiredX, Math.max(0, sw - pw)));
        if (!animatingPanel) {
            panelDock.setTranslationY(0f);
        }
    }

    private void positionPoint(TriggerPoints.Point point, TriggerPointView view) {
        if (view == null || stage.getWidth() <= 0 || stage.getHeight() <= 0) return;
        int minPx = TriggerPointView.minSizePx(this);
        int w = TriggerPoints.span(point.width(), stage.getWidth(), minPx);
        int h = TriggerPoints.span(point.height(), stage.getHeight(), minPx);
        FrameLayout.LayoutParams layout = (FrameLayout.LayoutParams) view.getLayoutParams();
        if (layout.width != w || layout.height != h) {
            layout.width = w;
            layout.height = h;
            view.setLayoutParams(layout);
        }
        view.setTranslationX(TriggerPoints.offset(point.x(), stage.getWidth(), w));
        view.setTranslationY(TriggerPoints.offset(point.y(), stage.getHeight(), h));
        if (point.number() == selected) {
            view.post(this::syncAssistDrag);
        }
    }

    private void syncAssistDrag() {
        if (assistDragView != null) {
            assistDragView.sync();
        }
    }

    private void saveGeometry(int number, View view) {
        int sw = stage.getWidth();
        int sh = stage.getHeight();
        if (sw <= 0 || sh <= 0) return;
        float newW = Math.max(TriggerPoints.MIN_SIZE, Math.min(TriggerPoints.MAX_SIZE, view.getWidth() / (float) sw));
        float newH = Math.max(TriggerPoints.MIN_SIZE, Math.min(TriggerPoints.MAX_SIZE, view.getHeight() / (float) sh));
        library.triggerPoints.update(number, point -> point.resize(newW, newH).at(
                TriggerPoints.fraction(view.getTranslationX(), sw, view.getWidth(), point.x()),
                TriggerPoints.fraction(view.getTranslationY(), sh, view.getHeight(), point.y())));
    }

    private void attachZoneGesture(TriggerPointView view, int number) {
        view.setOnTouchListener(new View.OnTouchListener() {
            private final int slop = ViewConfiguration.get(TriggerPointActivity.this).getScaledTouchSlop();
            private float startX;
            private float startY;
            private float originX;
            private float originY;
            private int originW;
            private int originH;
            private boolean draggable;
            private boolean resizing;
            private boolean moved;

            @Override public boolean onTouch(View v, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN -> {
                        startX = event.getRawX();
                        startY = event.getRawY();
                        originX = view.getTranslationX();
                        originY = view.getTranslationY();
                        originW = view.getWidth();
                        originH = view.getHeight();
                        TriggerPoints.Point current = library.triggerPoints.find(number);
                        draggable = current != null && !current.locked();
                        resizing = draggable && view.isInResizeHandle(event.getX(), event.getY());
                        moved = false;
                        select(number);
                        return true;
                    }
                    case MotionEvent.ACTION_MOVE -> {
                        float dx = event.getRawX() - startX;
                        float dy = event.getRawY() - startY;
                        if (draggable && (moved || Math.hypot(dx, dy) > slop)) {
                            moved = true;
                            if (resizing) {
                                int minPx = TriggerPointView.minSizePx(TriggerPointActivity.this);
                                int maxW = Math.max(minPx, Math.round(stage.getWidth() - originX));
                                int maxH = Math.max(minPx, Math.round(stage.getHeight() - originY));
                                int newW = Math.max(minPx, Math.min(maxW, Math.round(originW + dx)));
                                int newH = Math.max(minPx, Math.min(maxH, Math.round(originH + dy)));
                                FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) view.getLayoutParams();
                                lp.width = newW;
                                lp.height = newH;
                                view.setLayoutParams(lp);
                                view.post(TriggerPointActivity.this::syncAssistDrag);
                            } else {
                                view.setTranslationX(confine(originX + dx, stage.getWidth() - view.getWidth()));
                                view.setTranslationY(confine(originY + dy, stage.getHeight() - view.getHeight()));
                                syncAssistDrag();
                            }
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP -> {
                        if (moved) {
                            saveGeometry(number, view);
                            if (resizing) renderSelection();
                            else syncAssistDrag();
                        } else {
                            v.performClick();
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                        if (moved) {
                            saveGeometry(number, view);
                            syncAssistDrag();
                        }
                        moved = false;
                        draggable = false;
                        resizing = false;
                        return true;
                    }
                    default -> {
                        return true;
                    }
                }
            }
        });
    }

    private void movePanelHorizontallyWith(View handle) {
        handle.setOnTouchListener(new View.OnTouchListener() {
            private final int slop = ViewConfiguration.get(TriggerPointActivity.this).getScaledTouchSlop();
            private float startX;
            private float originX;
            private boolean moved;

            @Override public boolean onTouch(View view, MotionEvent event) {
                if (panelCollapsed || animatingPanel) return false;
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN -> {
                        startX = event.getRawX();
                        originX = panelDock.getTranslationX();
                        moved = false;
                        return true;
                    }
                    case MotionEvent.ACTION_MOVE -> {
                        float dx = event.getRawX() - startX;
                        if (moved || Math.abs(dx) > slop) {
                            moved = true;
                            int maxX = Math.max(0, stage.getWidth() - panelDock.getWidth());
                            panelDock.setTranslationX(confine(originX + dx, maxX));
                            panelDock.setTranslationY(0f);
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        if (moved && stage.getWidth() > 0) {
                            float center = panelDock.getTranslationX() + panelDock.getWidth() / 2f;
                            panelCenterX = Math.max(0f, Math.min(1f, center / stage.getWidth()));
                        }
                        return true;
                    }
                    default -> {
                        return true;
                    }
                }
            }
        });
    }

    private void attachEdgeTabGesture(EdgeTriangleTab tab) {
        tab.setOnTouchListener(new View.OnTouchListener() {
            private final int slop = ViewConfiguration.get(TriggerPointActivity.this).getScaledTouchSlop();
            private float startX;
            private float originX;
            private boolean moved;

            @Override public boolean onTouch(View view, MotionEvent event) {
                if (animatingPanel) return true;
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN -> {
                        startX = event.getRawX();
                        originX = panelDock.getTranslationX();
                        moved = false;
                        return true;
                    }
                    case MotionEvent.ACTION_MOVE -> {
                        if (!panelCollapsed) {
                            float dx = event.getRawX() - startX;
                            if (moved || Math.abs(dx) > slop) {
                                moved = true;
                                int maxX = Math.max(0, stage.getWidth() - panelDock.getWidth());
                                panelDock.setTranslationX(confine(originX + dx, maxX));
                                panelDock.setTranslationY(0f);
                            }
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP -> {
                        if (moved && stage.getWidth() > 0) {
                            float center = panelDock.getTranslationX() + panelDock.getWidth() / 2f;
                            panelCenterX = Math.max(0f, Math.min(1f, center / stage.getWidth()));
                        } else {
                            view.performClick();
                            setPanelCollapsed(!panelCollapsed, true);
                        }
                        moved = false;
                        return true;
                    }
                    case MotionEvent.ACTION_CANCEL -> {
                        if (moved && stage.getWidth() > 0) {
                            float center = panelDock.getTranslationX() + panelDock.getWidth() / 2f;
                            panelCenterX = Math.max(0f, Math.min(1f, center / stage.getWidth()));
                        }
                        moved = false;
                        return true;
                    }
                    default -> {
                        return true;
                    }
                }
            }
        });
    }

    private final class AssistDragView extends View {
        private final Paint lineShadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint anchorPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint haloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ballFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ballStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint centerDotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        private boolean active;
        private float anchorX;
        private float anchorY;
        private float ballX;
        private float ballY;
        private float ballRadius;
        private int lockedSide;
        private boolean dragging;
        private float startRawX;
        private float startRawY;
        private float originPointX;
        private float originPointY;

        AssistDragView(Activity context) {
            super(context);
            float density = context.getResources().getDisplayMetrics().density;
            lineShadowPaint.setStyle(Paint.Style.STROKE);
            lineShadowPaint.setStrokeWidth(3.2f * density);
            lineShadowPaint.setStrokeCap(Paint.Cap.ROUND);
            lineShadowPaint.setColor(0x66000000);

            linePaint.setStyle(Paint.Style.STROKE);
            linePaint.setStrokeWidth(1.6f * density);
            linePaint.setStrokeCap(Paint.Cap.ROUND);
            linePaint.setColor(Ui.ACCENT);

            anchorPaint.setStyle(Paint.Style.FILL);
            anchorPaint.setColor(Ui.ACCENT);

            haloPaint.setStyle(Paint.Style.FILL);
            haloPaint.setColor(0x388de4a8);

            ballFillPaint.setStyle(Paint.Style.FILL);
            ballFillPaint.setColor(0xe61b1b1b);

            ballStrokePaint.setStyle(Paint.Style.STROKE);
            ballStrokePaint.setStrokeWidth(1.8f * density);
            ballStrokePaint.setColor(Ui.ACCENT);

            centerDotPaint.setStyle(Paint.Style.FILL);
            centerDotPaint.setColor(Ui.ACCENT);
        }

        void sync() {
            updateGeometry(dragging);
            invalidate();
        }

        private TriggerPointView selectedViewIfEligible() {
            if (!library.triggerPoints.assistDragEnabled()) return null;
            if (selected == NO_SELECTION) return null;
            TriggerPoints.Point pt = library.triggerPoints.find(selected);
            if (pt == null || pt.locked()) return null;
            TriggerPointView view = pointViews.get(selected);
            if (view == null || view.getWidth() <= 0 || view.getHeight() <= 0) return null;
            if (stage.getWidth() <= 0 || stage.getHeight() <= 0) return null;
            return view;
        }

        private void updateGeometry(boolean keepSide) {
            TriggerPointView target = selectedViewIfEligible();
            if (target == null) {
                active = false;
                if (!keepSide) lockedSide = 0;
                return;
            }
            int sw = stage.getWidth();
            int sh = stage.getHeight();
            float left = target.getTranslationX();
            float top = target.getTranslationY();
            float w = target.getWidth();
            float h = target.getHeight();
            float centerX = left + w / 2f;
            float centerY = top + h / 2f;

            // Match the visual size of the top-left "返回" button (~40dp diameter) so the ball is easy to see and grab.
            float diameter = dp(40);
            if (backButton != null && backButton.getWidth() > 0 && backButton.getHeight() > 0) {
                diameter = (backButton.getWidth() + backButton.getHeight()) / 2f;
            }
            ballRadius = diameter / 2f;

            int side;
            if (keepSide && lockedSide != 0) {
                side = lockedSide;
            } else {
                // On the left half of screen -> extend right (+1); on the right half -> extend left (-1).
                side = centerX <= sw / 2f ? 1 : -1;
                lockedSide = side;
            }

            float stemLength = Math.max(dp(64), Math.min(dp(116), w * 0.72f));
            anchorX = side > 0 ? (left + w) : left;
            anchorY = centerY;

            float pad = ballRadius + dp(8);
            float rawBallX = anchorX + side * (stemLength + ballRadius);
            // If clamped too close to the trigger box on the opposite side, allow flipping when not dragging.
            if (!keepSide && ((side > 0 && rawBallX > sw - pad) || (side < 0 && rawBallX < pad))) {
                side = -side;
                lockedSide = side;
                anchorX = side > 0 ? (left + w) : left;
                rawBallX = anchorX + side * (stemLength + ballRadius);
            }
            ballX = Math.max(pad, Math.min(sw - pad, rawBallX));
            ballY = Math.max(pad, Math.min(sh - pad, centerY));
            active = true;
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (!active) return;

            float dx = ballX - anchorX;
            float dy = ballY - anchorY;
            float dist = (float) Math.hypot(dx, dy);
            float lineEndX = ballX;
            float lineEndY = ballY;
            if (dist > ballRadius + 1f) {
                lineEndX = ballX - (dx / dist) * ballRadius;
                lineEndY = ballY - (dy / dist) * ballRadius;
            }

            canvas.drawLine(anchorX, anchorY, lineEndX, lineEndY, lineShadowPaint);
            canvas.drawLine(anchorX, anchorY, lineEndX, lineEndY, linePaint);
            canvas.drawCircle(anchorX, anchorY, Math.max(2f, 2.5f * getResources().getDisplayMetrics().density), anchorPaint);

            float haloR = ballRadius + (dragging ? dp(6) : dp(3));
            canvas.drawCircle(ballX, ballY, haloR, haloPaint);
            canvas.drawCircle(ballX, ballY, ballRadius, ballFillPaint);
            canvas.drawCircle(ballX, ballY, ballRadius, ballStrokePaint);
            canvas.drawCircle(ballX, ballY, Math.min(dp(4), Math.max(2f, ballRadius * 0.22f)), centerDotPaint);
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            if (!active) return false;
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN -> {
                    float hitRadius = Math.max(dp(26), ballRadius + dp(14));
                    if (Math.hypot(event.getX() - ballX, event.getY() - ballY) > hitRadius) {
                        return false;
                    }
                    TriggerPointView target = selectedViewIfEligible();
                    if (target == null) return false;
                    dragging = true;
                    startRawX = event.getRawX();
                    startRawY = event.getRawY();
                    originPointX = target.getTranslationX();
                    originPointY = target.getTranslationY();
                    invalidate();
                    return true;
                }
                case MotionEvent.ACTION_MOVE -> {
                    if (!dragging) return false;
                    TriggerPointView target = selectedViewIfEligible();
                    if (target == null) {
                        dragging = false;
                        return false;
                    }
                    float dx = event.getRawX() - startRawX;
                    float dy = event.getRawY() - startRawY;
                    target.setTranslationX(confine(originPointX + dx, Math.max(0, stage.getWidth() - target.getWidth())));
                    target.setTranslationY(confine(originPointY + dy, Math.max(0, stage.getHeight() - target.getHeight())));
                    updateGeometry(true);
                    invalidate();
                    return true;
                }
                case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (!dragging) return false;
                    dragging = false;
                    TriggerPointView target = selectedViewIfEligible();
                    if (target != null) {
                        saveGeometry(selected, target);
                    }
                    lockedSide = 0;
                    updateGeometry(false);
                    invalidate();
                    return true;
                }
                default -> {
                    return dragging;
                }
            }
        }
    }

    private final class EdgeTriangleTab extends View {
        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint triPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path pillPath = new Path();
        private final Path triPath = new Path();
        private boolean collapsed;

        EdgeTriangleTab(Activity context) {
            super(context);
            bgPaint.setStyle(Paint.Style.FILL);
            bgPaint.setColor(0xf01b1b1b);
            borderPaint.setStyle(Paint.Style.STROKE);
            borderPaint.setStrokeWidth(Math.max(1f, dp(1)));
            borderPaint.setColor(Ui.LINE);
            triPaint.setStyle(Paint.Style.FILL);
            triPaint.setColor(Ui.ACCENT);
            setClickable(true);
            setFocusable(true);
            updateContentDescription();
        }

        void setCollapsed(boolean value) {
            if (collapsed == value) return;
            collapsed = value;
            updateContentDescription();
            invalidate();
        }

        private void updateContentDescription() {
            setContentDescription(collapsed ? "展开热区设置面板" : "收起热区设置面板");
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float pillW = Math.min(w - dp(12), dp(68));
            float pillH = dp(22);
            float left = (w - pillW) / 2f;
            float right = left + pillW;
            float r = dp(10);

            pillPath.reset();
            pillPath.moveTo(left, 0f);
            pillPath.lineTo(right, 0f);
            pillPath.lineTo(right, pillH - r);
            pillPath.quadTo(right, pillH, right - r, pillH);
            pillPath.lineTo(left + r, pillH);
            pillPath.quadTo(left, pillH, left, pillH - r);
            pillPath.close();

            canvas.drawPath(pillPath, bgPaint);

            // Stroke only left, bottom corners, and right edge so the tab merges seamlessly with the top edge / panel bottom.
            pillPath.reset();
            pillPath.moveTo(left, 0f);
            pillPath.lineTo(left, pillH - r);
            pillPath.quadTo(left, pillH, left + r, pillH);
            pillPath.lineTo(right - r, pillH);
            pillPath.quadTo(right, pillH, right, pillH - r);
            pillPath.lineTo(right, 0f);
            canvas.drawPath(pillPath, borderPaint);

            float cx = w / 2f;
            float cy = pillH / 2f;
            float density = getResources().getDisplayMetrics().density;
            float halfW = 6.5f * density;
            float halfH = 4f * density;
            float offset = 0.5f * density;
            triPath.reset();
            if (collapsed) {
                // Downward triangle ▼ when folded at top edge (tap to expand).
                triPath.moveTo(cx - halfW, cy - halfH + offset);
                triPath.lineTo(cx + halfW, cy - halfH + offset);
                triPath.lineTo(cx, cy + halfH + offset);
            } else {
                // Upward triangle ▲ when expanded (tap to collapse).
                triPath.moveTo(cx - halfW, cy + halfH - offset);
                triPath.lineTo(cx + halfW, cy + halfH - offset);
                triPath.lineTo(cx, cy - halfH - offset);
            }
            triPath.close();
            canvas.drawPath(triPath, triPaint);
        }
    }

    private void requestPermission() {
        askedForOverlay = true;
        new AlertDialog.Builder(this).setTitle("允许触发热区显示在其他应用上方")
                .setMessage("在系统设置中为「SR 音效轮盘」开启悬浮窗权限。")
                .setPositiveButton("去设置", (dialog, which) -> {
                    try {
                        requestedOverlay = true;
                        startActivityForResult(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:" + getPackageName())), OVERLAY_PERMISSION);
                    } catch (ActivityNotFoundException error) {
                        requestedOverlay = false;
                        toast("此设备没有提供悬浮窗权限页面");
                    }
                }).setNegativeButton("稍后", null).show();
    }

    private void updatePermissionButton() {
        if (toggleOverlayBtn != null) {
            boolean on = library.triggerPoints.enabled();
            toggleOverlayBtn.setText(on ? "固定触发热区：已开启（点此关闭）" : "固定触发热区：已关闭（点此开启）");
            toggleOverlayBtn.setTextColor(on ? Ui.ACCENT : Ui.SECONDARY);
            toggleOverlayBtn.setBackground(new RippleDrawable(
                    ColorStateList.valueOf(0x288de4a8),
                    Ui.shape(this, on ? 0xff1b2b22 : Ui.CONTROL, 8, on ? 0xff3b6e50 : Ui.LINE),
                    null));
        }
        boolean needOverlay = !library.triggerPoints.passthroughEnabled() || library.triggerPoints.showMarkers();
        permission.setVisibility(!pointViews.isEmpty() && needOverlay && !Settings.canDrawOverlays(this)
                ? View.VISIBLE : View.GONE);
    }

    private void toggleTriggerOverlay() {
        boolean next = !library.triggerPoints.enabled();
        library.triggerPoints.setEnabled(next);
        if (next) {
            if (library.triggerPoints.all().isEmpty()) {
                toast("已开启，请先框选热区并绑定音效");
            } else {
                startOverlayIfAllowed();
                toast("已开启固定触发热区");
            }
        } else {
            stopService(new Intent(this, TriggerOverlayService.class));
            toast("已关闭固定触发热区");
        }
        updatePermissionButton();
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == OVERLAY_PERMISSION && requestedOverlay) {
            requestedOverlay = false;
            if (!Settings.canDrawOverlays(this)) toast("授予悬浮窗权限后，热区边框才能显示在其他应用上方");
        } else if (request == PICK_BACKGROUND && result == RESULT_OK && data != null && data.getData() != null) {
            importBackgroundUri(data.getData());
        }
    }

    private void startOverlayIfAllowed() {
        if (!library.triggerPoints.enabled()) return;
        if (library.triggerPoints.all().isEmpty()) return;
        boolean canPassthrough = library.triggerPoints.passthroughEnabled()
                && VirtualMicController.get(this).hasShizukuPermission();
        if (!canPassthrough && !Settings.canDrawOverlays(this)) return;
        if (TriggerOverlayService.isRunning()) return;
        try {
            startForegroundService(new Intent(this, TriggerOverlayService.class));
        } catch (IllegalStateException | SecurityException error) {
            toast("无法启动音效触发热区");
            return;
        }
        if (Build.VERSION.SDK_INT >= 33 && !library.preferences.getBoolean("notificationAsked", false)
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            library.preferences.edit().putBoolean("notificationAsked", true).apply();
            requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, NOTIFICATION_PERMISSION);
        }
    }

    private static float confine(float value, int maximum) {
        return Math.max(0, Math.min(value, maximum));
    }

    private static FrameLayout.LayoutParams anchored(int width, int height) {
        return new FrameLayout.LayoutParams(width, height, Gravity.TOP | Gravity.LEFT);
    }

    private int dp(int value) {
        return Ui.dp(this, value);
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }
}
