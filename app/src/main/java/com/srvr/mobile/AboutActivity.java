package com.srvr.mobile;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.ColorStateList;
import android.graphics.Insets;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.StrictMode;
import android.provider.DocumentsContract;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class AboutActivity extends Activity {
    private static final int WHITE_DIVIDER = 0x33ffffff;
    private static final int CHEVRON_TINT = 0xff666666;
    private static final String EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents";
    private static final String[] KNOWN_FILE_MANAGERS = {
            "com.android.fileexplorer",
            "com.mi.android.globalFileexplorer",
            "bin.mt.plus",
            "bin.mt.plus.canary",
            "com.google.android.documentsui",
            "com.android.documentsui",
            "ru.zdevs.zarchiver",
            "ru.zdevs.zarchiver.pro",
            "pl.solidexplorer2",
            "com.mixplorer",
            "com.mixplorer.silver",
            "com.estrongs.android.pop",
            "com.cxinventor.file.explorer",
            "com.google.android.apps.nbu.files",
            "com.coloros.filemanager",
            "com.oneplus.filemanager",
            "com.vivo.filemanager",
            "com.huawei.filemanager",
            "com.hihonor.filemanager",
            "com.sec.android.app.myfiles",
            "com.meizu.filemanager",
            "com.android.filemanager"
    };
    private static final Set<String> EXCLUDED_WILDCARD_PACKAGES = new HashSet<>(Arrays.asList(
            "com.baidu.netdisk",
            "com.netease.mobimail",
            "com.tencent.mm",
            "com.tencent.mobileqq",
            "com.alibaba.android.rimet",
            "com.eg.android.AlipayGphone",
            "com.ss.android.ugc.aweme"
    ));

    private ScrollView scroll;
    private LinearLayout safety;
    private LinearLayout developer;
    private TextView builtinCountView;
    private TextView importedCountView;
    private TextView storagePathView;
    private boolean openingFolder;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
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

        TextView title = Ui.text(this, getString(R.string.about_title), 19, Ui.TEXT, true);
        markHeading(title);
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
        LinearLayout body = Ui.column(this);
        body.setPadding(dp(10), dp(10), dp(10), dp(24));
        scroll.addView(body, new ScrollView.LayoutParams(Ui.MATCH, Ui.WRAP));
        contentHost.addView(scroll, new FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH, Gravity.CENTER_HORIZONTAL));
        root.addView(contentHost, new LinearLayout.LayoutParams(Ui.MATCH, 0, 1));

        LinearLayout version = Ui.card(this);
        LinearLayout versionRow = Ui.row(this);
        LinearLayout versionText = Ui.column(this);
        String appName = getApplicationInfo().loadLabel(getPackageManager()).toString();
        Ui.below(versionText, Ui.text(this, appName, 18, Ui.TEXT, true), 0);
        Ui.below(versionText, Ui.text(this, versionLabel(), 14, Ui.ACCENT, true), 4);
        versionRow.addView(versionText, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
        ImageView appIcon = new ImageView(this);
        appIcon.setImageResource(R.drawable.ic_app_logo);
        appIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        appIcon.setContentDescription(appName);
        LinearLayout.LayoutParams appIconLp = new LinearLayout.LayoutParams(dp(48), dp(48));
        appIconLp.setMarginStart(dp(12));
        versionRow.addView(appIcon, appIconLp);
        Ui.below(version, versionRow, 0);
        Ui.below(body, version, 0);

        buildStorageCard(body);

        safety = fold(body, R.string.about_safety, state != null && state.getBoolean("safetyExpanded"));
        label(safety, R.string.about_behaviour_title, 0);
        paragraph(safety, R.string.about_behaviour, 4);
        paragraph(safety, R.string.about_permissions, 8);
        label(safety, R.string.about_files_title, 14);
        paragraph(safety, R.string.about_preferences, 4);
        paragraph(safety, R.string.about_imports, 6);
        paragraph(safety, R.string.about_logs, 6);
        label(safety, R.string.about_notice_title, 14);
        paragraph(safety, R.string.about_notice_third_party, 4);
        paragraph(safety, R.string.about_notice_account, 6);
        paragraph(safety, R.string.about_notice_fair_play, 6);

        developer = fold(body, R.string.about_developer, state != null && state.getBoolean("developerExpanded"));
        paragraph(developer, R.string.about_original_author, 0);
        paragraph(developer, R.string.about_mobile_author, 16);
        label(developer, R.string.about_ai_title, 12);
        paragraph(developer, R.string.about_ai_process, 4);
        label(developer, R.string.about_updates_title, 12);
        paragraph(developer, R.string.about_updates, 4);
        label(developer, R.string.about_feedback_title, 12);
        paragraph(developer, R.string.about_feedback, 4);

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
        refreshStorageCounts();
        SoundLibrary.get(this).syncExternalSoundFoldersAsync();
        if (state != null) scroll.post(() -> scroll.scrollTo(0, state.getInt("scrollY")));
    }

    @Override protected void onResume() {
        super.onResume();
        refreshStorageCounts();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putBoolean("safetyExpanded", safety.getVisibility() == View.VISIBLE);
        state.putBoolean("developerExpanded", developer.getVisibility() == View.VISIBLE);
        state.putInt("scrollY", scroll.getScrollY());
        super.onSaveInstanceState(state);
    }

    private void buildStorageCard(LinearLayout parent) {
        LinearLayout card = Ui.column(this);
        card.setBackground(Ui.shape(this, Ui.CARD, 10, 0));
        card.setClipToOutline(true);

        LinearLayout header = Ui.row(this);
        header.setMinimumHeight(dp(46));
        header.setPadding(dp(16), dp(10), dp(16), dp(10));
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_nav_library);
        icon.setColorFilter(Ui.ACCENT);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(20), dp(20));
        iconLp.setMarginEnd(dp(10));
        header.addView(icon, iconLp);
        TextView heading = Ui.text(this, "存储设置", 14, Ui.ACCENT, true);
        markHeading(heading);
        header.addView(heading, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
        card.addView(header, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));

        addWhiteDivider(card);
        addStorageRow(card, "音效存储总文件夹", "内置 + 已导入", () -> openRealSoundFolder(SoundLibrary.get(this).externalSoundsRoot(), "音效存储总文件夹"));

        addWhiteDivider(card);
        builtinCountView = addStorageRow(card, "内置音效文件夹", "", () -> openRealSoundFolder(SoundLibrary.get(this).externalBuiltinDir(), "内置音效文件夹"));

        addWhiteDivider(card);
        importedCountView = addStorageRow(card, "已导入音效文件夹", "", () -> openRealSoundFolder(SoundLibrary.get(this).externalImportedDir(), "已导入音效文件夹"));

        addWhiteDivider(card);
        LinearLayout pathRow = Ui.row(this);
        pathRow.setPadding(dp(16), dp(10), dp(16), dp(12));
        pathRow.setClickable(true);
        pathRow.setFocusable(true);
        pathRow.setBackground(new RippleDrawable(
                ColorStateList.valueOf(0x288de4a8),
                new ColorDrawable(Ui.CARD),
                null));
        storagePathView = Ui.text(this, "", 12, Ui.SECONDARY, false);
        storagePathView.setLineSpacing(dp(2), 1f);
        pathRow.addView(storagePathView, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
        TextView copyTag = Ui.text(this, "复制", 12, Ui.ACCENT, true);
        LinearLayout.LayoutParams copyLp = new LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP);
        copyLp.setMarginStart(dp(10));
        pathRow.addView(copyTag, copyLp);
        pathRow.setOnClickListener(view -> copyPathToClipboard(SoundLibrary.get(this).externalSoundsRoot()));
        card.addView(pathRow, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));

        Ui.below(parent, card, 10);
    }

    private TextView addStorageRow(LinearLayout group, String label, String value, Runnable onClick) {
        LinearLayout row = Ui.row(this);
        row.setMinimumHeight(dp(52));
        row.setPadding(dp(16), dp(11), dp(14), dp(11));
        row.setClickable(true);
        row.setFocusable(true);
        row.setBackground(new RippleDrawable(
                ColorStateList.valueOf(0x288de4a8),
                new ColorDrawable(Ui.CARD),
                null));
        row.setOnClickListener(view -> onClick.run());

        row.addView(Ui.text(this, label, 15, Ui.TEXT, false),
                new LinearLayout.LayoutParams(0, Ui.WRAP, 1));

        TextView rightText = Ui.text(this, value, 13, Ui.SECONDARY, false);
        LinearLayout.LayoutParams valLp = new LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP);
        valLp.setMarginStart(dp(8));
        valLp.setMarginEnd(dp(6));
        row.addView(rightText, valLp);

        ImageView chevron = new ImageView(this);
        chevron.setImageResource(R.drawable.ic_chevron_right);
        chevron.setColorFilter(CHEVRON_TINT);
        row.addView(chevron, new LinearLayout.LayoutParams(dp(16), dp(16)));

        group.addView(row, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));
        return rightText;
    }

    private void addWhiteDivider(LinearLayout group) {
        View line = new View(this);
        line.setBackgroundColor(WHITE_DIVIDER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.MATCH, Math.max(1, dp(0.6f)));
        lp.setMarginStart(dp(16));
        group.addView(line, lp);
    }

    private void refreshStorageCounts() {
        SoundLibrary lib = SoundLibrary.get(this);
        if (builtinCountView != null) {
            builtinCountView.setText(lib.bundledOnly().size() + " 个音效");
        }
        if (importedCountView != null) {
            int imported = lib.importedOnly().size();
            importedCountView.setText(imported > 0 ? imported + " 个音效" : "暂无导入");
        }
        if (storagePathView != null) {
            storagePathView.setText("目录：" + SoundLibrary.displayPath(lib.externalSoundsRoot()));
        }
    }

    private enum LaunchMode {
        XIAOMI,
        MT_MANAGER,
        DOCUMENTS_UI,
        GENERIC_DIR
    }

    private record FileManagerOption(String packageName, String label, Drawable icon, LaunchMode mode) {}

    private void openRealSoundFolder(File targetDir, String title) {
        if (openingFolder) return;
        openingFolder = true;
        SoundLibrary lib = SoundLibrary.get(this);
        new Thread(() -> {
            lib.syncExternalSoundFolders();
            runOnUiThread(() -> {
                openingFolder = false;
                if (isFinishing() || isDestroyed()) return;
                showFileManagerChooser(targetDir, title);
            });
        }, "srvr-sync-storage").start();
    }

    private void showFileManagerChooser(File targetDir, String title) {
        List<FileManagerOption> options = discoverFileManagers();
        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        LinearLayout container = Ui.column(this);
        container.setBackground(Ui.shape(this, Ui.CARD, 12, 0));
        container.setClipToOutline(true);
        container.setPadding(0, dp(16), 0, dp(8));

        TextView heading = Ui.text(this, "选择软件打开 · " + title, 16, Ui.TEXT, true);
        heading.setPadding(dp(18), 0, dp(18), dp(4));
        container.addView(heading, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));

        TextView sub = Ui.text(this, SoundLibrary.displayPath(targetDir), 12, Ui.SECONDARY, false);
        sub.setPadding(dp(18), 0, dp(18), dp(12));
        container.addView(sub, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));

        View topLine = new View(this);
        topLine.setBackgroundColor(WHITE_DIVIDER);
        container.addView(topLine, new LinearLayout.LayoutParams(Ui.MATCH, Math.max(1, dp(0.6f))));

        ScrollView listScroll = new ScrollView(this);
        listScroll.setVerticalScrollBarEnabled(false);
        LinearLayout list = Ui.column(this);
        listScroll.addView(list, new ScrollView.LayoutParams(Ui.MATCH, Ui.WRAP));
        container.addView(listScroll, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));

        builder.setView(container);
        AlertDialog dialog = builder.create();

        for (int i = 0; i < options.size(); i++) {
            FileManagerOption option = options.get(i);
            if (i > 0) addWhiteDivider(list);
            addChooserAppRow(list, option.icon(), option.label(), modeHint(option.mode()), () -> {
                dialog.dismiss();
                if (!launchFileManager(option, targetDir)) {
                    Toast.makeText(this, "无法使用 " + option.label() + " 打开该目录，已尝试系统方式", Toast.LENGTH_SHORT).show();
                    launchSystemChooser(targetDir, title);
                }
            });
        }

        if (!options.isEmpty()) addWhiteDivider(list);
        addChooserActionRow(list, "更多系统应用打开…", "调用系统应用选择器", () -> {
            dialog.dismiss();
            launchSystemChooser(targetDir, title);
        });

        addWhiteDivider(list);
        addChooserActionRow(list, "复制目录路径", targetDir.getAbsolutePath(), () -> {
            dialog.dismiss();
            copyPathToClipboard(targetDir);
        });

        dialog.show();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(Ui.shape(this, Ui.CARD, 12, 0));
        }
    }

    private void addChooserAppRow(LinearLayout parent, Drawable icon, String name, String hint, Runnable onClick) {
        LinearLayout row = Ui.row(this);
        row.setMinimumHeight(dp(56));
        row.setPadding(dp(18), dp(10), dp(16), dp(10));
        row.setClickable(true);
        row.setFocusable(true);
        row.setBackground(new RippleDrawable(
                ColorStateList.valueOf(0x288de4a8),
                new ColorDrawable(Ui.CARD),
                null));
        row.setOnClickListener(view -> onClick.run());

        ImageView iv = new ImageView(this);
        if (icon != null) iv.setImageDrawable(icon);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams ivLp = new LinearLayout.LayoutParams(dp(32), dp(32));
        ivLp.setMarginEnd(dp(12));
        row.addView(iv, ivLp);

        LinearLayout texts = Ui.column(this);
        texts.addView(Ui.text(this, name, 15, Ui.TEXT, false),
                new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));
        if (hint != null && !hint.isEmpty()) {
            Ui.below(texts, Ui.text(this, hint, 12, Ui.SECONDARY, false), 2);
        }
        row.addView(texts, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));

        ImageView chevron = new ImageView(this);
        chevron.setImageResource(R.drawable.ic_chevron_right);
        chevron.setColorFilter(CHEVRON_TINT);
        row.addView(chevron, new LinearLayout.LayoutParams(dp(16), dp(16)));

        parent.addView(row, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));
    }

    private void addChooserActionRow(LinearLayout parent, String title, String subtitle, Runnable onClick) {
        LinearLayout row = Ui.row(this);
        row.setMinimumHeight(dp(50));
        row.setPadding(dp(18), dp(10), dp(16), dp(10));
        row.setClickable(true);
        row.setFocusable(true);
        row.setBackground(new RippleDrawable(
                ColorStateList.valueOf(0x288de4a8),
                new ColorDrawable(Ui.CARD),
                null));
        row.setOnClickListener(view -> onClick.run());

        LinearLayout texts = Ui.column(this);
        texts.addView(Ui.text(this, title, 14, Ui.ACCENT, true),
                new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));
        if (subtitle != null && !subtitle.isEmpty()) {
            TextView sub = Ui.text(this, subtitle, 11, Ui.SECONDARY, false);
            sub.setSingleLine(true);
            Ui.below(texts, sub, 2);
        }
        row.addView(texts, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));

        ImageView chevron = new ImageView(this);
        chevron.setImageResource(R.drawable.ic_chevron_right);
        chevron.setColorFilter(CHEVRON_TINT);
        row.addView(chevron, new LinearLayout.LayoutParams(dp(16), dp(16)));

        parent.addView(row, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));
    }

    private static String modeHint(LaunchMode mode) {
        return switch (mode) {
            case XIAOMI -> "直达真实目录 · 可返回上级";
            case MT_MANAGER -> "直达真实目录 · 双栏可返回上级";
            case DOCUMENTS_UI -> "系统文件浏览 · 可返回上级";
            case GENERIC_DIR -> "文件管理器打开";
        };
    }

    private List<FileManagerOption> discoverFileManagers() {
        PackageManager pm = getPackageManager();
        Map<String, FileManagerOption> found = new LinkedHashMap<>();

        for (String pkg : KNOWN_FILE_MANAGERS) {
            try {
                ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
                if (!info.enabled) continue;
                CharSequence rawLabel = pm.getApplicationLabel(info);
                String label = rawLabel != null && rawLabel.length() > 0 ? rawLabel.toString() : pkg;
                if ("com.google.android.documentsui".equals(pkg) || "com.android.documentsui".equals(pkg)) {
                    label = "系统文件 (" + label + ")";
                }
                Drawable icon = pm.getApplicationIcon(info);
                found.put(pkg, new FileManagerOption(pkg, label, icon, modeForPackage(pkg)));
            } catch (PackageManager.NameNotFoundException ignored) {}
        }

        Uri probeUri = DocumentsContract.buildDocumentUri(EXTERNAL_STORAGE_AUTHORITY, "primary:Android/media");
        for (String mime : new String[] {DocumentsContract.Document.MIME_TYPE_DIR, "resource/folder"}) {
            Intent probe = new Intent(Intent.ACTION_VIEW);
            probe.setDataAndType(probeUri, mime);
            List<ResolveInfo> resolved = pm.queryIntentActivities(probe, PackageManager.MATCH_DEFAULT_ONLY);
            for (ResolveInfo ri : resolved) {
                if (ri.activityInfo == null) continue;
                String pkg = ri.activityInfo.packageName;
                if (pkg == null || found.containsKey(pkg) || pkg.equals(getPackageName())
                        || EXCLUDED_WILDCARD_PACKAGES.contains(pkg)) {
                    continue;
                }
                try {
                    ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
                    CharSequence rawLabel = pm.getApplicationLabel(info);
                    String label = rawLabel != null && rawLabel.length() > 0 ? rawLabel.toString() : pkg;
                    found.put(pkg, new FileManagerOption(pkg, label, pm.getApplicationIcon(info), modeForPackage(pkg)));
                } catch (PackageManager.NameNotFoundException ignored) {}
            }
        }

        return new ArrayList<>(found.values());
    }

    private static LaunchMode modeForPackage(String pkg) {
        if ("com.android.fileexplorer".equals(pkg) || "com.mi.android.globalFileexplorer".equals(pkg)) {
            return LaunchMode.XIAOMI;
        }
        if ("bin.mt.plus".equals(pkg) || "bin.mt.plus.canary".equals(pkg)) {
            return LaunchMode.MT_MANAGER;
        }
        if ("com.google.android.documentsui".equals(pkg) || "com.android.documentsui".equals(pkg)) {
            return LaunchMode.DOCUMENTS_UI;
        }
        return LaunchMode.GENERIC_DIR;
    }

    private boolean launchFileManager(FileManagerOption option, File targetDir) {
        String pkg = option.packageName();
        switch (option.mode()) {
            case XIAOMI -> {
                Intent tabIntent = new Intent(Intent.ACTION_VIEW);
                tabIntent.setComponent(new ComponentName(pkg, "com.android.fileexplorer.FileExplorerTabActivity"));
                tabIntent.putExtra("current_directory", targetDir.getAbsolutePath());
                tabIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                if (tryStartActivity(tabIntent)) return true;

                Intent miuiOpen = new Intent("miui.intent.action.OPEN");
                miuiOpen.setData(Uri.fromFile(targetDir));
                miuiOpen.setPackage(pkg);
                miuiOpen.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                if (tryStartActivityAllowingFileUri(miuiOpen)) return true;
            }
            case MT_MANAGER -> {
                File mtTarget = mtManagerAnchorFile(targetDir);
                Intent mtOpen = new Intent(Intent.ACTION_VIEW);
                mtOpen.setComponent(new ComponentName(pkg, pkg + ".OpenFileActivity"));
                mtOpen.setDataAndType(Uri.fromFile(mtTarget), "application/octet-stream");
                mtOpen.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                if (tryStartActivityAllowingFileUri(mtOpen)) return true;

                Intent mtPkg = new Intent(Intent.ACTION_VIEW);
                mtPkg.setDataAndType(Uri.fromFile(mtTarget), "application/octet-stream");
                mtPkg.setPackage(pkg);
                mtPkg.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                if (tryStartActivityAllowingFileUri(mtPkg)) return true;
            }
            case DOCUMENTS_UI -> {
                Uri docUri = buildExternalStorageDocumentUri(targetDir);
                if (docUri != null) {
                    Intent docIntent = new Intent(Intent.ACTION_VIEW);
                    docIntent.setDataAndType(docUri, DocumentsContract.Document.MIME_TYPE_DIR);
                    docIntent.setPackage(pkg);
                    docIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                    if (tryStartActivity(docIntent)) return true;
                }
            }
            case GENERIC_DIR -> {
                Uri docUri = buildExternalStorageDocumentUri(targetDir);
                if (docUri != null) {
                    Intent docIntent = new Intent(Intent.ACTION_VIEW);
                    docIntent.setDataAndType(docUri, DocumentsContract.Document.MIME_TYPE_DIR);
                    docIntent.setPackage(pkg);
                    docIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                    if (tryStartActivity(docIntent)) return true;
                }
                for (String mime : new String[] {"resource/folder", "*/*"}) {
                    Intent fileIntent = new Intent(Intent.ACTION_VIEW);
                    fileIntent.setDataAndType(Uri.fromFile(targetDir), mime);
                    fileIntent.setPackage(pkg);
                    fileIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    if (tryStartActivityAllowingFileUri(fileIntent)) return true;
                }
                Intent launch = getPackageManager().getLaunchIntentForPackage(pkg);
                if (launch != null) {
                    launch.putExtra("current_directory", targetDir.getAbsolutePath());
                    launch.putExtra("path", targetDir.getAbsolutePath());
                    copyPathToClipboard(targetDir);
                    if (tryStartActivity(launch)) return true;
                }
            }
        }
        return false;
    }

    private void launchSystemChooser(File targetDir, String title) {
        Uri docUri = buildExternalStorageDocumentUri(targetDir);
        if (docUri != null) {
            Intent docIntent = new Intent(Intent.ACTION_VIEW);
            docIntent.setDataAndType(docUri, DocumentsContract.Document.MIME_TYPE_DIR);
            docIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            if (tryStartActivity(Intent.createChooser(docIntent, "选择应用打开 · " + title))) return;
        }
        Intent folderIntent = new Intent(Intent.ACTION_VIEW);
        folderIntent.setDataAndType(Uri.fromFile(targetDir), "resource/folder");
        if (tryStartActivityAllowingFileUri(Intent.createChooser(folderIntent, "选择应用打开 · " + title))) return;

        copyPathToClipboard(targetDir);
        Toast.makeText(this, "未找到可用的文件管理器，已复制真实路径", Toast.LENGTH_LONG).show();
    }

    private static File mtManagerAnchorFile(File targetDir) {
        if (targetDir == null) return null;
        if (!targetDir.isDirectory()) return targetDir;
        File[] children = targetDir.listFiles();
        File fallbackHidden = null;
        if (children != null) {
            Arrays.sort(children, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
            for (File child : children) {
                if (child.isFile()) {
                    if (!child.getName().startsWith(".")) return child;
                    if (fallbackHidden == null) fallbackHidden = child;
                }
            }
        }
        if (fallbackHidden != null) return fallbackHidden;
        File nomedia = new File(targetDir, ".nomedia");
        try {
            if (nomedia.createNewFile() || nomedia.isFile()) return nomedia;
        } catch (java.io.IOException ignored) {}
        return targetDir;
    }

    private static Uri buildExternalStorageDocumentUri(File dir) {
        String rel = SoundLibrary.primaryRelativePath(dir);
        if (rel == null) return null;
        return DocumentsContract.buildDocumentUri(EXTERNAL_STORAGE_AUTHORITY, "primary:" + rel);
    }

    private boolean tryStartActivity(Intent intent) {
        try {
            startActivity(intent);
            return true;
        } catch (ActivityNotFoundException | SecurityException | IllegalArgumentException ignored) {
            return false;
        }
    }

    private boolean tryStartActivityAllowingFileUri(Intent intent) {
        StrictMode.VmPolicy previous = StrictMode.getVmPolicy();
        try {
            StrictMode.setVmPolicy(new StrictMode.VmPolicy.Builder().build());
            startActivity(intent);
            return true;
        } catch (ActivityNotFoundException | SecurityException | IllegalArgumentException ignored) {
            return false;
        } finally {
            StrictMode.setVmPolicy(previous);
        }
    }

    private void copyPathToClipboard(File dir) {
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null && dir != null) {
            cm.setPrimaryClip(ClipData.newPlainText("SRVR 音效目录", dir.getAbsolutePath()));
            Toast.makeText(this, "已复制目录路径：" + SoundLibrary.displayPath(dir), Toast.LENGTH_SHORT).show();
        }
    }

    private String versionLabel() {
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            if (info.versionName != null) return getString(R.string.about_version, info.versionName);
        } catch (PackageManager.NameNotFoundException ignored) {
        }
        return getString(R.string.about_version_unavailable);
    }

    private LinearLayout fold(LinearLayout parent, int titleId, boolean expanded) {
        LinearLayout card = Ui.column(this);
        card.setBackground(Ui.shape(this, Ui.CARD, 10, 0));
        card.setClipToOutline(true);
        Button header = Ui.button(this, "", false);
        header.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        header.setBackground(new RippleDrawable(ColorStateList.valueOf(0x288de4a8),
                new ColorDrawable(Ui.CARD), null));
        markHeading(header);
        Ui.below(card, header, 0);

        LinearLayout details = Ui.column(this);
        int padding = dp(14);
        details.setPadding(padding, 0, padding, padding);
        String title = getString(titleId);
        setExpanded(header, details, title, expanded);
        header.setOnClickListener(view -> setExpanded(header, details, title, details.getVisibility() != View.VISIBLE));
        Ui.below(card, details, 0);
        Ui.below(parent, card, 10);
        return details;
    }

    private void setExpanded(Button header, LinearLayout details, String title, boolean expanded) {
        details.setVisibility(expanded ? View.VISIBLE : View.GONE);
        header.setText((expanded ? "▾  " : "▸  ") + title);
        String state = getString(expanded ? R.string.about_expanded : R.string.about_collapsed);
        if (Build.VERSION.SDK_INT >= 30) {
            header.setContentDescription(title);
            header.setStateDescription(state);
        } else {
            header.setContentDescription(title + "，" + state);
        }
    }

    private void label(LinearLayout parent, int id, int gap) {
        TextView label = Ui.text(this, getString(id), 15, Ui.TEXT, true);
        markHeading(label);
        Ui.below(parent, label, gap);
    }

    private void paragraph(LinearLayout parent, int id, int gap) {
        TextView text = Ui.text(this, getString(id), 14, Ui.SECONDARY, false);
        text.setLineSpacing(dp(3), 1f);
        Ui.below(parent, text, gap);
    }

    private static void markHeading(View view) {
        if (Build.VERSION.SDK_INT >= 28) view.setAccessibilityHeading(true);
    }

    private int dp(float value) {
        return Ui.dp(this, value);
    }
}
