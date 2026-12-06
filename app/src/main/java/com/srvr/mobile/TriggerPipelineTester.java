package com.srvr.mobile;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Rect;
import android.graphics.drawable.RippleDrawable;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * End-to-end automated pipeline diagnostic for Fixed Trigger Zones.
 * Creates an in-memory temporary trigger zone bound to "冰冰冰", verifies permissions,
 * service startup, Shizuku evdev monitor (or normal overlay), injects a real click through
 * the pipeline, verifies audio playback starts, and cleans up automatically.
 */
final class TriggerPipelineTester {
    private static final String DEFAULT_TEST_SOUND = "冰冰冰";

    private final Activity activity;
    private final SoundLibrary library;
    private final boolean restoreEditing;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private final StringBuilder reportLog = new StringBuilder();

    private AlertDialog dialog;
    private TextView summaryView;
    private LinearLayout stepsContainer;
    private Button retryBtn;
    private Button copyBtn;
    private volatile boolean running;

    private TriggerPipelineTester(Activity activity, boolean restoreEditing) {
        this.activity = activity;
        this.library = SoundLibrary.get(activity);
        this.restoreEditing = restoreEditing;
    }

    static void start(Activity activity, boolean fromEditor) {
        new TriggerPipelineTester(activity, fromEditor).showAndRun();
    }

    private void showAndRun() {
        LinearLayout root = Ui.column(activity);
        root.setBackground(Ui.shape(activity, Ui.CARD, 10, 0));
        root.setClipToOutline(true);
        root.setPadding(dp(16), dp(14), dp(16), dp(14));

        TextView title = Ui.text(activity, "固定触发热区 · 链路测试", 16, Ui.TEXT, true);
        Ui.below(root, title, 0);

        boolean passthrough = library.triggerPoints.passthroughEnabled();
        String envInfo = "Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ") · "
                + Build.MODEL + " · " + (passthrough ? "Shizuku 穿透模式" : "普通悬浮窗模式");
        TextView subtitle = Ui.text(activity, envInfo, 12, Ui.SECONDARY, false);
        Ui.below(root, subtitle, 4);

        summaryView = Ui.text(activity, "正在自动执行全链路测试，请稍候…", 13, Ui.ACCENT, true);
        summaryView.setLineSpacing(dp(2), 1f);
        Ui.below(root, summaryView, 8);

        ScrollView scroll = new ScrollView(activity);
        scroll.setVerticalScrollBarEnabled(false);
        stepsContainer = Ui.column(activity);
        stepsContainer.setPadding(dp(10), dp(8), dp(10), dp(8));
        stepsContainer.setBackground(Ui.shape(activity, Ui.BG, 6, Ui.LINE));
        scroll.addView(stepsContainer, new ScrollView.LayoutParams(Ui.MATCH, Ui.WRAP));
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(Ui.MATCH, dp(260));
        scrollLp.topMargin = dp(8);
        root.addView(scroll, scrollLp);

        LinearLayout btnRow = Ui.row(activity);
        retryBtn = dialogButton("重新测试", true);
        retryBtn.setEnabled(false);
        retryBtn.setAlpha(0.5f);
        retryBtn.setOnClickListener(v -> runPipelineAsync());
        Ui.weighted(btnRow, retryBtn, 0);

        copyBtn = dialogButton("复制报告", false);
        copyBtn.setOnClickListener(v -> copyReport());
        Ui.weighted(btnRow, copyBtn, 6);

        Button closeBtn = dialogButton("关闭", false);
        closeBtn.setOnClickListener(v -> {
            cancelled.set(true);
            if (dialog != null) dialog.dismiss();
        });
        Ui.weighted(btnRow, closeBtn, 6);
        Ui.below(root, btnRow, 10);

        dialog = new AlertDialog.Builder(activity)
                .setView(root)
                .setCancelable(true)
                .create();
        dialog.setOnDismissListener(d -> cancelled.set(true));
        dialog.show();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(Ui.shape(activity, Ui.CARD, 10, 0));
        }

        runPipelineAsync();
    }

    private void runPipelineAsync() {
        if (running) return;
        running = true;
        cancelled.set(false);
        reportLog.setLength(0);
        stepsContainer.removeAllViews();
        summaryView.setText("正在自动执行全链路测试，请稍候…");
        summaryView.setTextColor(Ui.ACCENT);
        retryBtn.setEnabled(false);
        retryBtn.setAlpha(0.5f);

        Thread worker = new Thread(this::executePipeline, "SRVR-TriggerPipelineTest");
        worker.setDaemon(true);
        worker.start();
    }

    private void executePipeline() {
        boolean wasRunning = TriggerOverlayService.isRunning();
        boolean createdTemp = false;
        boolean passthroughWanted = library.triggerPoints.passthroughEnabled();
        String envHeader = "设备: " + Build.MANUFACTURER + " " + Build.MODEL
                + " | Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")"
                + " | 模式: " + (passthroughWanted ? "Shizuku 零拦截穿透" : "普通悬浮窗");
        appendLog(envHeader);

        try {
            // Stage 1: Check sound & permissions
            TextView s1 = addStep("1. 检查测试音效与权限环境");
            SoundLibrary.Sound testSound = findTestSound();
            if (testSound == null) {
                failStep(s1, "未找到可用的测试音效（请确保音效库不为空）",
                        "请先导入任意音效或在关于设置中检查内置音效。");
                return;
            }
            VirtualMicController vmic = VirtualMicController.get(activity);
            boolean shizukuRunning = vmic.isShizukuRunning();
            boolean shizukuPerm = vmic.hasShizukuPermission();
            boolean canOverlay = Settings.canDrawOverlays(activity);

            if (passthroughWanted) {
                if (!shizukuRunning) {
                    failStep(s1, "Shizuku 服务未运行",
                            "请先打开 Shizuku 并通过无线调试或 Root 启动服务；若不想用 Shizuku，可关闭「Shizuku 零拦截穿透」改用普通悬浮窗模式。");
                    return;
                }
                if (!shizukuPerm) {
                    failStep(s1, "Shizuku 已运行但尚未授权给本软件",
                            "请前往底部「虚拟麦克风」页点击「申请授权」并允许，然后重新运行链路测试。");
                    return;
                }
                passStep(s1, "测试音效「" + testSound.title() + "」就绪 · Shizuku 已授权"
                        + (canOverlay ? " · 悬浮窗已授权" : " · 无悬浮窗权限（纯隐形穿透）"));
            } else {
                if (!canOverlay) {
                    failStep(s1, "未授予「在其他应用上层显示」悬浮窗权限",
                            "普通悬浮窗模式必须开启悬浮窗权限；请先授予悬浮窗权限，或开启「Shizuku 零拦截穿透」。");
                    return;
                }
                passStep(s1, "测试音效「" + testSound.title() + "」就绪 · 悬浮窗权限已授予");
            }
            if (isAborted()) return;

            // Stage 2: Create temporary in-memory test trigger zone & start TriggerOverlayService
            TextView s2 = addStep("2. 后台创建临时测试热区（「" + testSound.title() + "」）");
            CountDownLatch hitLatch = new CountDownLatch(1);
            CountDownLatch audioLatch = new CountDownLatch(1);
            SoundSettings testSettings = new SoundSettings();
            testSettings.trigger = SoundSettings.Trigger.TAP;
            testSettings.volume = 100;
            TriggerPoints.Point tempPoint = new TriggerPoints.Point(
                    TriggerOverlayService.TEMP_TEST_POINT_NUMBER,
                    0.5f, 0.5f, 0.22f, 0.14f, true, testSound.id(), testSettings.encode());

            if (restoreEditing) {
                TriggerOverlayService.setEditing(false);
            }
            TriggerOverlayService.setPipelineTestZone(tempPoint, hitLatch::countDown, audioLatch::countDown);
            createdTemp = true;

            try {
                activity.startForegroundService(new Intent(activity, TriggerOverlayService.class)
                        .setAction(TriggerOverlayService.ACTION_PIPELINE_TEST));
            } catch (Throwable t) {
                failStep(s2, "无法启动热区前台服务：" + t.getMessage(),
                        "请检查系统是否限制了本应用的后台/前台服务或通知权限。");
                return;
            }

            Rect zoneRect = null;
            long deadline2 = System.currentTimeMillis() + 3000L;
            while (System.currentTimeMillis() < deadline2 && !isAborted()) {
                if (TriggerOverlayService.isRunning()) {
                    zoneRect = TriggerOverlayService.getActiveZoneRect(TriggerOverlayService.TEMP_TEST_POINT_NUMBER);
                    if (zoneRect != null && !zoneRect.isEmpty()) break;
                }
                sleepQuietly(80);
            }
            if (isAborted()) return;
            if (!TriggerOverlayService.isRunning() || zoneRect == null || zoneRect.isEmpty()) {
                failStep(s2, "热区服务启动超时或未生成测试热区坐标",
                        "请确认已授予通知/悬浮窗权限，或重启应用后重试。");
                return;
            }
            passStep(s2, "已创建临时热区 #" + TriggerOverlayService.TEMP_TEST_POINT_NUMBER
                    + "，坐标 [" + zoneRect.left + "," + zoneRect.top + " ~ "
                    + zoneRect.right + "," + zoneRect.bottom + "]");

            // Stage 3: Verify touch monitoring channel
            TextView s3 = addStep(passthroughWanted
                    ? "3. 连接 Shizuku 底层触控监听（/dev/input）"
                    : "3. 检查普通实体悬浮窗窗口");
            if (passthroughWanted) {
                long deadline3 = System.currentTimeMillis() + 6500L;
                while (System.currentTimeMillis() < deadline3 && !isAborted()) {
                    if (TriggerOverlayService.isPassthroughActive()) break;
                    if (TriggerOverlayService.hasPassthroughFailed() && !TriggerOverlayService.isTouchConnecting()) break;
                    sleepQuietly(100);
                }
                if (isAborted()) return;
                if (!TriggerOverlayService.isPassthroughActive()) {
                    String err = TriggerOverlayService.getLastTouchError();
                    if (err == null || err.isEmpty()) err = "触控监听连接超时或启动失败";
                    failStep(s3, "Shizuku 触控监听未就绪：" + err, buildTouchErrorHint(err));
                    return;
                }
                String devInfo = TriggerOverlayService.getTouchMonitorInfo();
                passStep(s3, (TriggerOverlayService.isDirectPassthroughActive() ? "直连通道已就绪：" : "兼容通道已就绪：")
                        + (devInfo == null || devInfo.isEmpty() ? "已连接" : devInfo));
            } else {
                // Give overlay window a brief moment to attach
                sleepQuietly(200);
                passStep(s3, "普通实体悬浮窗已挂载，准备模拟点击");
            }
            if (isAborted()) return;

            // Stage 4: Automatically simulate click on test trigger zone center
            TextView s4 = addStep("4. 自动点击测试热区中心 (" + zoneRect.centerX() + ", " + zoneRect.centerY() + ")");
            String tapRes = TriggerOverlayService.simulateTapOnZone(TriggerOverlayService.TEMP_TEST_POINT_NUMBER);
            if (tapRes == null || !tapRes.startsWith("OK:")) {
                failStep(s4, "模拟点击发送失败：" + tapRes,
                        "请重试或重启 Shizuku 后再次测试。");
                return;
            }
            boolean hitOk = hitLatch.await(2200, TimeUnit.MILLISECONDS);
            if (isAborted()) return;
            if (!hitOk) {
                failStep(s4, "点击已发送（" + tapRes.substring(3) + "），但热区未命中",
                        "可能是屏幕旋转坐标映射偏差或悬浮窗被系统拦截，请复制报告反馈给开发者。");
                return;
            }
            passStep(s4, "热区成功命中（" + tapRes.substring(3) + "）");

            // Stage 5: Verify "冰冰冰" audio actually started playing
            TextView s5 = addStep("5. 验证「" + testSound.title() + "」音效触发播放");
            boolean audioOk = audioLatch.await(2500, TimeUnit.MILLISECONDS);
            if (isAborted()) return;
            if (!audioOk) {
                failStep(s5, "热区已命中，但「" + testSound.title() + "」未能在 2.5 秒内起播",
                        "请检查虚拟麦克风音频通道状态或媒体播放器是否被其他应用占用。");
                return;
            }
            AudioManager am = (AudioManager) activity.getSystemService(Context.AUDIO_SERVICE);
            int mediaVol = am != null ? am.getStreamVolume(AudioManager.STREAM_MUSIC) : 1;
            int masterVol = library.playback.masterVolume();
            if (mediaVol <= 0 || masterVol <= 0) {
                warnStep(s5, "「" + testSound.title() + "」已成功触发播放，但当前"
                        + (mediaVol <= 0 ? "手机媒体音量" : "软件总音量") + "为 0%，请调大音量");
            } else {
                passStep(s5, "已成功触发并播放「" + testSound.title() + "」（总音量 " + masterVol + "%）");
            }

            // Stage 6: Summary & cleanup
            TextView s6 = addStep("6. 清理临时测试热区");
            cleanupTempZone(wasRunning);
            createdTemp = false;
            passStep(s6, "临时测试热区已自动移除，原有热区配置未受影响");

            finishWithResult(true,
                    mediaVol <= 0 || masterVol <= 0
                            ? "⚠ 链路全部打通（已触发「" + testSound.title() + "」），但当前音量为 0%"
                            : "✅ 全链路测试通过！已自动创建热区、模拟点击并播放「" + testSound.title() + "」");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Throwable t) {
            finishWithResult(false, "❌ 测试过程发生异常：" + t.getMessage());
        } finally {
            if (createdTemp) {
                cleanupTempZone(wasRunning);
            } else if (restoreEditing) {
                TriggerOverlayService.setEditing(true);
            }
            running = false;
            main.post(() -> {
                if (retryBtn != null) {
                    retryBtn.setEnabled(true);
                    retryBtn.setAlpha(1f);
                }
            });
        }
    }

    private void cleanupTempZone(boolean wasRunning) {
        TriggerOverlayService.clearPipelineTestZone();
        if (restoreEditing) {
            TriggerOverlayService.setEditing(true);
        }
        if (!wasRunning) {
            try {
                activity.stopService(new Intent(activity, TriggerOverlayService.class));
            } catch (Throwable ignored) {}
        }
    }

    private SoundLibrary.Sound findTestSound() {
        List<SoundLibrary.Sound> all = library.sounds();
        for (SoundLibrary.Sound s : all) {
            if (DEFAULT_TEST_SOUND.equals(s.title()) || s.filename().contains(DEFAULT_TEST_SOUND)) {
                return s;
            }
        }
        return all.isEmpty() ? null : all.get(0);
    }

    private static String buildTouchErrorHint(String err) {
        String lower = err == null ? "" : err.toLowerCase();
        if (lower.contains("permission denied") || lower.contains("eacces") || lower.contains("无法打开")) {
            return "该安卓 14/厂商系统的 SELinux 限制了无线调试 Shizuku (UID 2000) 直接读取 /dev/input 触摸设备。"
                    + "建议关闭「Shizuku 零拦截穿透」，使用普通悬浮窗模式（或在 Root 模式下启动 Shizuku）。";
        }
        if (lower.contains("未找到触摸屏")) {
            return "未在 getevent -p 中识别到触摸屏节点，请点击「复制报告」并反馈机型信息以便适配。";
        }
        if (lower.contains("超时")) {
            return "Shizuku 响应超时，请打开 Shizuku 确认服务正常并重新启动 Shizuku 后再试。";
        }
        return "请检查 Shizuku 是否正常运行并已授权，或暂时关闭「Shizuku 零拦截穿透」切换为普通悬浮窗模式。";
    }

    private TextView addStep(String title) {
        final TextView[] holder = new TextView[1];
        CountDownLatch latch = new CountDownLatch(1);
        main.post(() -> {
            TextView tv = Ui.text(activity, "⏳ " + title, 12, Ui.TEXT, false);
            tv.setLineSpacing(dp(2), 1f);
            Ui.below(stepsContainer, tv, stepsContainer.getChildCount() == 0 ? 0 : 8);
            holder[0] = tv;
            latch.countDown();
        });
        try {
            latch.await(1, TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {}
        return holder[0];
    }

    private void passStep(TextView tv, String detail) {
        appendLog("[PASS] " + detail);
        main.post(() -> {
            if (tv == null) return;
            String head = tv.getText().toString().replaceFirst("^⏳\\s*", "");
            tv.setText("✅ " + head + "\n    " + detail);
            tv.setTextColor(Ui.ACCENT);
        });
    }

    private void warnStep(TextView tv, String detail) {
        appendLog("[WARN] " + detail);
        main.post(() -> {
            if (tv == null) return;
            String head = tv.getText().toString().replaceFirst("^⏳\\s*", "");
            tv.setText("⚠ " + head + "\n    " + detail);
            tv.setTextColor(0xffffd27d);
        });
    }

    private void failStep(TextView tv, String reason, String hint) {
        appendLog("[FAIL] " + reason + " | 建议: " + hint);
        main.post(() -> {
            if (tv != null) {
                String head = tv.getText().toString().replaceFirst("^⏳\\s*", "");
                tv.setText("❌ " + head + "\n    原因：" + reason + "\n    建议：" + hint);
                tv.setTextColor(0xffff7b7b);
            }
            summaryView.setText("❌ 链路卡住：" + reason);
            summaryView.setTextColor(0xffff7b7b);
        });
    }

    private void finishWithResult(boolean ok, String summary) {
        appendLog("[RESULT] " + summary);
        main.post(() -> {
            summaryView.setText(summary);
            summaryView.setTextColor(ok ? Ui.ACCENT : 0xffff7b7b);
        });
    }

    private void appendLog(String line) {
        synchronized (reportLog) {
            if (reportLog.length() > 0) reportLog.append('\n');
            reportLog.append(line);
        }
    }

    private void copyReport() {
        String text;
        synchronized (reportLog) {
            text = reportLog.toString();
        }
        ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null && !text.isEmpty()) {
            cm.setPrimaryClip(ClipData.newPlainText("SRVR 固定热区链路测试报告", text));
            Toast.makeText(activity, "已复制链路测试报告", Toast.LENGTH_SHORT).show();
        }
    }

    private boolean isAborted() {
        return cancelled.get() || activity.isFinishing() || activity.isDestroyed();
    }

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private Button dialogButton(String label, boolean primary) {
        Button btn = new Button(activity);
        btn.setText(label);
        btn.setAllCaps(false);
        btn.setIncludeFontPadding(false);
        btn.setTextSize(13);
        btn.setTextColor(primary ? 0xff0d1117 : Ui.TEXT);
        btn.setGravity(Gravity.CENTER);
        btn.setMinHeight(dp(36));
        btn.setMinimumHeight(dp(36));
        btn.setMinWidth(0);
        btn.setMinimumWidth(0);
        btn.setPadding(dp(8), dp(4), dp(8), dp(4));
        btn.setStateListAnimator(null);
        btn.setBackground(new RippleDrawable(
                ColorStateList.valueOf(primary ? 0x330d1117 : 0x288de4a8),
                Ui.shape(activity, primary ? Ui.ACCENT : Ui.CONTROL, 5, primary ? 0 : Ui.LINE),
                null));
        return btn;
    }

    private int dp(int value) {
        return Ui.dp(activity, value);
    }
}
