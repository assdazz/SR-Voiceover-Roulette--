package com.srvr.mobile;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Insets;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputFilter;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.view.animation.DecelerateInterpolator;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

public final class MainActivity extends Activity {
    static final String EXTRA_TAB = "com.srvr.mobile.EXTRA_TAB";
    static final int TAB_WHEEL = 0;
    static final int TAB_LIBRARY = 1;
    static final int TAB_MIC = 2;
    static final int TAB_SETTINGS = 3;

    private static final int NAV_INACTIVE_ICON = 0xffb4b4b4;
    private static final int NAV_INACTIVE_TEXT = 0xff9a9a9a;

    private SoundLibrary library;
    private LinearLayout topBarContainer;
    private ImageView topLogo;
    private TextView topTitle;
    private Button topTriggerButton;
    private TextView topMicBadge;
    private FrameLayout contentHost;
    private ScrollView scroll;
    private LinearLayout body;
    private LinearLayout bottomBarContainer;
    private final ImageView[] navIcons = new ImageView[4];
    private final TextView[] navLabels = new TextView[4];
    private View micActiveDot;

    private WheelView wheel;
    private Button prevGroupButton;
    private Button nextGroupButton;
    private TextView groupTitleText;
    private TextView groupIndexText;
    private Button deleteSlot;
    private LinearLayout soundParameters;

    private VirtuMicPanel virtuMicPanel;
    private SettingsPanel settingsPanel;

    private int activeTab = TAB_WHEEL;
    private final int[] tabScrollY = new int[4];
    private int selectedPage = -1;
    private int selectedSlot = -1;
    private String selectedSoundId;
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private boolean suppressOrderRefresh;
    private LinearLayout librarySoundsGroup;
    private final List<SoundRowHolder> librarySoundHolders = new ArrayList<>();
    private SoundRowHolder openDeleteRow;

    private final VirtualMicController.Listener micStateChanged = this::updateMicIndicators;

    private final SharedPreferences.OnSharedPreferenceChangeListener settingsChanged = (prefs, key) -> {
        if (key == null) return;
        if ((key.equals(SoundLibrary.IMPORTS) || key.equals(SoundLibrary.SETS)
                || key.equals(SoundLibrary.HIDDEN_BUNDLED)
                || (key.equals(SoundLibrary.SOUND_ORDER) && !suppressOrderRefresh))
                && activeTab == TAB_LIBRARY) {
            renderTab(false);
        }
        if (key.equals(SoundLibrary.BANK) || key.equals(SoundLibrary.GROUPS)
                || key.equals(SoundLibrary.IMPORTS)
                || key.equals(SoundLibrary.HIDDEN_BUNDLED)
                || key.equals(SoundLibrary.SETS)
                || key.startsWith(SoundLibrary.SLOT_PREFIX)) {
            refreshWheel();
        }
        if (key.equals(FloatingSettings.WHEEL_SIZE)
                || key.equals(FloatingSettings.WHEEL_HUB_RATIO)
                || key.equals(FloatingSettings.WHEEL_CONTROL_THICKNESS)
                || key.equals(FloatingSettings.POSITION_X)) {
            configureWheel();
        }
        if (key.equals(PlaybackSettings.SEQUENCE_MS) && soundParameters != null) {
            int last = soundParameters.getChildCount() - 1;
            if (soundParameters.getChildAt(last) instanceof SoundSettingsPanel panel) panel.refreshSequenceHint();
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setVolumeControlStream(android.media.AudioManager.STREAM_MUSIC);
        library = SoundLibrary.get(this);
        settingsPanel = new SettingsPanel(this, library);
        virtuMicPanel = new VirtuMicPanel(this);

        if (state != null) {
            activeTab = clampTab(state.getInt("activeTab", TAB_WHEEL));
            selectedPage = state.getInt("selectedPage", -1);
            selectedSlot = state.getInt("selectedSlot", -1);
            selectedSoundId = state.getString("selectedSoundId");
            settingsPanel.restoreState(state);
        } else if (getIntent() != null && getIntent().hasExtra(EXTRA_TAB)) {
            activeTab = clampTab(getIntent().getIntExtra(EXTRA_TAB, TAB_WHEEL));
        }

        buildScreen();
        renderTab(false);
        library.preferences.registerOnSharedPreferenceChangeListener(settingsChanged);
        VirtualMicController.get(this).addListener(micStateChanged);
        updateMicIndicators();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent != null && intent.hasExtra(EXTRA_TAB)) {
            int target = clampTab(intent.getIntExtra(EXTRA_TAB, TAB_WHEEL));
            if (target != activeTab) {
                switchToTab(target);
            }
        }
    }

    @Override protected void onResume() {
        super.onResume();
        updateMicIndicators();
        if (activeTab == TAB_MIC && virtuMicPanel != null) virtuMicPanel.onResume();
        if (activeTab == TAB_SETTINGS && settingsPanel != null) settingsPanel.onResume();
    }

    @Override protected void onPause() {
        if (virtuMicPanel != null) virtuMicPanel.onPause();
        super.onPause();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putInt("activeTab", activeTab);
        state.putInt("selectedPage", selectedPage);
        state.putInt("selectedSlot", selectedSlot);
        state.putString("selectedSoundId", selectedSoundId);
        if (settingsPanel != null) settingsPanel.saveState(state);
        super.onSaveInstanceState(state);
    }

    @Override protected void onDestroy() {
        if (virtuMicPanel != null) virtuMicPanel.detach();
        if (settingsPanel != null) settingsPanel.detach();
        VirtualMicController.get(this).removeListener(micStateChanged);
        library.preferences.unregisterOnSharedPreferenceChangeListener(settingsChanged);
        super.onDestroy();
    }

    private static int clampTab(int tab) {
        return Math.max(TAB_WHEEL, Math.min(TAB_SETTINGS, tab));
    }

    private void buildScreen() {
        LinearLayout root = Ui.column(this);
        root.setBackgroundColor(Ui.BG);

        // Top header bar (WeChat light-black surface blending smoothly into status bar)
        topBarContainer = Ui.column(this);
        topBarContainer.setBackgroundColor(Ui.NAV_BG);

        LinearLayout topRow = Ui.row(this);
        topRow.setPadding(dp(16), dp(8), dp(16), dp(8));
        topRow.setMinimumHeight(dp(52));

        topLogo = new ImageView(this);
        topLogo.setImageResource(R.drawable.ic_app_logo);
        LinearLayout.LayoutParams logoLp = new LinearLayout.LayoutParams(dp(28), dp(28));
        logoLp.setMarginEnd(dp(10));
        topRow.addView(topLogo, logoLp);

        topTitle = Ui.text(this, "SR 音效轮盘", 19, Ui.TEXT, true);
        if (Build.VERSION.SDK_INT >= 28) topTitle.setAccessibilityHeading(true);
        topRow.addView(topTitle, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));

        topTriggerButton = Ui.button(this, "触发热区", false);
        topTriggerButton.setTextSize(12);
        topTriggerButton.setMinWidth(dp(48));
        topTriggerButton.setMinimumWidth(dp(48));
        topTriggerButton.setMinHeight(dp(34));
        topTriggerButton.setMinimumHeight(dp(34));
        topTriggerButton.setPadding(dp(10), 0, dp(10), 0);
        topTriggerButton.setBackground(new RippleDrawable(ColorStateList.valueOf(0x308de4a8),
                Ui.shape(this, Ui.CONTROL, 5, Ui.LINE), null));
        Drawable triggerIcon = getDrawable(R.drawable.ic_set_trigger);
        if (triggerIcon != null) {
            triggerIcon = triggerIcon.mutate();
            triggerIcon.setTint(Ui.ACCENT);
            int iconSize = dp(16);
            triggerIcon.setBounds(0, 0, iconSize, iconSize);
            topTriggerButton.setCompoundDrawablesRelative(triggerIcon, null, null, null);
            topTriggerButton.setCompoundDrawablePadding(dp(6));
        }
        topTriggerButton.setContentDescription("音效固定触发点（实验性）");
        topTriggerButton.setOnClickListener(view -> startActivity(
                new Intent(this, TriggerPointActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)));
        topRow.addView(topTriggerButton, new LinearLayout.LayoutParams(Ui.WRAP, dp(34)));

        topMicBadge = Ui.text(this, "", 12, Ui.SECONDARY, true);
        topMicBadge.setPadding(dp(10), dp(4), dp(10), dp(4));
        topMicBadge.setVisibility(View.GONE);
        topRow.addView(topMicBadge, new LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP));

        topBarContainer.addView(topRow, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));
        topBarContainer.addView(hairline(), new LinearLayout.LayoutParams(Ui.MATCH, dp(1)));
        root.addView(topBarContainer, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));

        // Middle scrollable content area (max 560dp centered)
        contentHost = new FrameLayout(this);
        contentHost.setBackgroundColor(Ui.BG);
        scroll = new ScrollView(this) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                int maxW = Math.min(MeasureSpec.getSize(widthSpec), dp(560));
                super.onMeasure(MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.EXACTLY), heightSpec);
            }
        };
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        body = Ui.column(this);
        body.setPadding(dp(14), dp(12), dp(14), dp(22));
        scroll.addView(body, new ScrollView.LayoutParams(Ui.MATCH, Ui.WRAP));
        contentHost.addView(scroll, new FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH, Gravity.CENTER_HORIZONTAL));
        root.addView(contentHost, new LinearLayout.LayoutParams(Ui.MATCH, 0, 1));

        // Bottom WeChat-style 4-tab navigation bar
        bottomBarContainer = Ui.column(this);
        bottomBarContainer.setBackgroundColor(Ui.NAV_BG);
        bottomBarContainer.addView(hairline(), new LinearLayout.LayoutParams(Ui.MATCH, dp(1)));

        LinearLayout navRow = Ui.row(this);
        navRow.setBaselineAligned(false);
        navRow.setMinimumHeight(dp(58));
        navRow.addView(buildNavItem(TAB_WHEEL, R.drawable.ic_nav_wheel, "轮盘", false),
                new LinearLayout.LayoutParams(0, dp(58), 1));
        navRow.addView(buildNavItem(TAB_LIBRARY, R.drawable.ic_nav_library, "音效库", false),
                new LinearLayout.LayoutParams(0, dp(58), 1));
        navRow.addView(buildNavItem(TAB_MIC, R.drawable.ic_microphone, "虚拟麦克风", true),
                new LinearLayout.LayoutParams(0, dp(58), 1));
        navRow.addView(buildNavItem(TAB_SETTINGS, R.drawable.ic_settings, "设置", false),
                new LinearLayout.LayoutParams(0, dp(58), 1));
        bottomBarContainer.addView(navRow, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));
        root.addView(bottomBarContainer, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));

        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                Insets safe = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                topBarContainer.setPadding(safe.left, safe.top, safe.right, 0);
                contentHost.setPadding(safe.left, 0, safe.right, 0);
                bottomBarContainer.setPadding(safe.left, 0, safe.right, safe.bottom);
                return insets;
            });
        } else {
            getWindow().setStatusBarColor(Ui.NAV_BG);
            getWindow().setNavigationBarColor(Ui.NAV_BG);
        }

        setContentView(root);
        root.requestApplyInsets();
    }

    private View hairline() {
        View line = new View(this);
        line.setBackgroundColor(Ui.LINE);
        return line;
    }

    private View buildNavItem(int tabIndex, int iconRes, String label, boolean withStatusDot) {
        LinearLayout item = Ui.column(this);
        item.setGravity(Gravity.CENTER);
        item.setClickable(true);
        item.setFocusable(true);
        item.setContentDescription(label);
        item.setBackground(new RippleDrawable(ColorStateList.valueOf(0x288de4a8), null, null));
        item.setOnClickListener(view -> switchToTab(tabIndex));

        FrameLayout iconBox = new FrameLayout(this);
        int boxW = dp(34);
        int boxH = dp(26);
        ImageView icon = new ImageView(this);
        icon.setImageResource(iconRes);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        iconBox.addView(icon, new FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER));

        if (withStatusDot) {
            micActiveDot = new View(this);
            GradientDrawable dot = new GradientDrawable();
            dot.setShape(GradientDrawable.OVAL);
            dot.setColor(Ui.ACCENT);
            dot.setStroke(dp(1.5f), Ui.NAV_BG);
            micActiveDot.setBackground(dot);
            micActiveDot.setVisibility(View.GONE);
            FrameLayout.LayoutParams dotLp = new FrameLayout.LayoutParams(dp(9), dp(9), Gravity.TOP | Gravity.END);
            dotLp.topMargin = dp(1);
            dotLp.setMarginEnd(dp(1));
            iconBox.addView(micActiveDot, dotLp);
        }

        item.addView(iconBox, new LinearLayout.LayoutParams(boxW, boxH));

        TextView text = Ui.text(this, label, 11, NAV_INACTIVE_TEXT, false);
        text.setMaxLines(1);
        text.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP);
        textLp.topMargin = dp(3);
        item.addView(text, textLp);

        navIcons[tabIndex] = icon;
        navLabels[tabIndex] = text;
        return item;
    }

    private void switchToTab(int target) {
        if (target == activeTab) return;
        tabScrollY[activeTab] = scroll.getScrollY();
        activeTab = target;
        renderTab(false);
    }

    private void updateBottomNavAppearance() {
        for (int i = 0; i < 4; i++) {
            boolean selected = (i == activeTab);
            if (navIcons[i] != null) {
                navIcons[i].setColorFilter(selected ? Ui.ACCENT : NAV_INACTIVE_ICON);
            }
            if (navLabels[i] != null) {
                navLabels[i].setTextColor(selected ? Ui.ACCENT : NAV_INACTIVE_TEXT);
                navLabels[i].setTypeface(Typeface.DEFAULT, selected ? Typeface.BOLD : Typeface.NORMAL);
            }
        }
    }

    private void updateTopBar() {
        topLogo.setVisibility(activeTab == TAB_WHEEL ? View.VISIBLE : View.GONE);
        topTriggerButton.setVisibility(activeTab == TAB_WHEEL ? View.VISIBLE : View.GONE);
        topMicBadge.setVisibility(activeTab == TAB_MIC ? View.VISIBLE : View.GONE);
        topTitle.setText(switch (activeTab) {
            case TAB_LIBRARY -> "音效库";
            case TAB_MIC -> "虚拟麦克风";
            case TAB_SETTINGS -> "设置";
            default -> "SR 音效轮盘";
        });
        updateMicIndicators();
    }

    private void updateMicIndicators() {
        boolean active = VirtualMicController.get(this).isActive();
        if (micActiveDot != null) {
            micActiveDot.setVisibility(active ? View.VISIBLE : View.GONE);
        }
        if (topMicBadge != null) {
            topMicBadge.setText(active ? "● 运行中" : "● 未开启");
            topMicBadge.setTextColor(active ? Ui.ACCENT : Ui.SECONDARY);
            topMicBadge.setBackground(Ui.shape(this, active ? 0xff1b2b22 : Ui.CONTROL, 12,
                    active ? 0xff3b6e50 : Ui.LINE));
        }
    }

    private void renderTab(boolean resetScroll) {
        int restoreY = resetScroll ? 0 : tabScrollY[activeTab];
        if (virtuMicPanel != null) virtuMicPanel.detach();
        if (settingsPanel != null) settingsPanel.detach();

        body.removeAllViews();
        uiHandler.removeCallbacksAndMessages(null);
        body.setClipChildren(false);
        body.setClipToPadding(false);
        wheel = null;
        prevGroupButton = null;
        nextGroupButton = null;
        groupTitleText = null;
        groupIndexText = null;
        deleteSlot = null;
        soundParameters = null;
        librarySoundsGroup = null;
        librarySoundHolders.clear();
        openDeleteRow = null;

        updateBottomNavAppearance();
        updateTopBar();
        if (activeTab == TAB_SETTINGS || activeTab == TAB_LIBRARY) {
            body.setPadding(0, dp(10), 0, dp(24));
        } else {
            body.setPadding(dp(10), dp(10), dp(10), dp(24));
        }

        switch (activeTab) {
            case TAB_WHEEL -> showWheel();
            case TAB_LIBRARY -> showLibrary();
            case TAB_MIC -> virtuMicPanel.buildInto(body);
            case TAB_SETTINGS -> settingsPanel.buildInto(body);
            default -> showWheel();
        }
        scroll.post(() -> scroll.scrollTo(0, restoreY));
    }

    private void showWheel() {
        LinearLayout board = Ui.card(this);
        board.setBackground(Ui.shape(this, Ui.CARD, 5, 0));

        LinearLayout groupBar = Ui.row(this);
        groupBar.setBaselineAligned(false);
        int navSize = dp(42);
        prevGroupButton = compactNavButton("‹", "上一组", navSize);
        prevGroupButton.setOnClickListener(view -> library.previousPage());
        groupBar.addView(prevGroupButton, new LinearLayout.LayoutParams(navSize, navSize));

        LinearLayout groupPill = Ui.row(this);
        groupPill.setPadding(dp(10), dp(4), dp(10), dp(4));
        groupPill.setBackground(new RippleDrawable(ColorStateList.valueOf(0x308de4a8),
                Ui.shape(this, Ui.BG, 5, Ui.LINE), null));
        groupPill.setClickable(true);
        groupPill.setFocusable(true);
        groupPill.setContentDescription("点击自定义当前轮盘组名称");
        groupPill.setOnClickListener(view -> showRenameGroupDialog());

        groupTitleText = Ui.text(this, "", 15, Ui.TEXT, true);
        groupTitleText.setMaxLines(1);
        groupTitleText.setEllipsize(TextUtils.TruncateAt.END);
        groupTitleText.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        groupPill.addView(groupTitleText, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));

        groupIndexText = Ui.text(this, "", 12, Ui.ACCENT, true);
        groupIndexText.setMaxLines(1);
        LinearLayout.LayoutParams indexLp = new LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP);
        indexLp.setMarginStart(dp(6));
        groupPill.addView(groupIndexText, indexLp);

        LinearLayout.LayoutParams pillLp = new LinearLayout.LayoutParams(0, navSize, 1);
        pillLp.setMarginStart(dp(6));
        pillLp.setMarginEnd(dp(6));
        groupBar.addView(groupPill, pillLp);

        nextGroupButton = compactNavButton("›", "下一组", navSize);
        nextGroupButton.setOnClickListener(view -> library.nextPage());
        LinearLayout.LayoutParams nextLp = new LinearLayout.LayoutParams(navSize, navSize);
        nextLp.setMarginEnd(dp(6));
        groupBar.addView(nextGroupButton, nextLp);

        Button addGroup = wheelButton("＋新组", true);
        addGroup.setTextSize(13);
        addGroup.setMinWidth(dp(56));
        addGroup.setMinimumWidth(dp(56));
        addGroup.setMinHeight(navSize);
        addGroup.setMinimumHeight(navSize);
        addGroup.setPadding(dp(10), 0, dp(10), 0);
        addGroup.setContentDescription("新增新的轮盘组");
        addGroup.setOnClickListener(view -> showAddGroupDialog());
        groupBar.addView(addGroup, new LinearLayout.LayoutParams(Ui.WRAP, navSize));
        Ui.below(board, groupBar, 0);

        wheel = new WheelView(this, this::selectSlot,
                slot -> assignSlot(library.page(), slot), () -> {});
        configureWheel();
        Ui.below(board, wheel, 8);
        FloatingSettings floating = library.floating;
        Ui.slider(board, "轮盘大小", floating.wheelSize(), FloatingSettings.MIN_WHEEL_SIZE,
                FloatingSettings.MAX_WHEEL_SIZE, FloatingSettings.WHEEL_SIZE_STEP,
                value -> value + "%", true, floating::saveWheelSize);
        Ui.slider(board, "中空比例", floating.wheelHubPercent(), FloatingSettings.MIN_WHEEL_HUB,
                FloatingSettings.MAX_WHEEL_HUB, FloatingSettings.WHEEL_HUB_STEP,
                value -> value + "%", false, floating::saveWheelHubPercent);
        Ui.slider(board, "第三圈厚度", floating.wheelControlPercent(), FloatingSettings.MIN_WHEEL_CONTROL,
                FloatingSettings.MAX_WHEEL_CONTROL, FloatingSettings.WHEEL_CONTROL_STEP,
                value -> value + "%", false, floating::saveWheelControlPercent);
        TextView help = Ui.text(this, "点击上方组名可改名或删组 · 选中扇区后可在下方调参", 13, Ui.SECONDARY, false);
        help.setGravity(Gravity.CENTER);
        Ui.below(board, help, 4);

        LinearLayout slotActions = Ui.row(this);
        Button edit = Ui.menuButton(this, "管理槽位");
        applyWheelButtonRadius(edit, false);
        edit.setOnClickListener(view -> showSlotList());
        Ui.weighted(slotActions, edit, 0);
        deleteSlot = wheelButton("删除选中音效配置", false);
        deleteSlot.setTextSize(13);
        deleteSlot.setOnClickListener(view -> deleteSelectedSlot());
        Ui.weighted(slotActions, deleteSlot, 8);
        Ui.below(board, slotActions, 12);

        Ui.below(body, board, 0);
        soundParameters = Ui.column(this);
        Ui.below(body, soundParameters, 10);
        refreshWheel();
    }

    private Button wheelButton(String label, boolean primary) {
        Button button = Ui.button(this, label, primary);
        applyWheelButtonRadius(button, primary);
        return button;
    }

    private void applyWheelButtonRadius(Button button, boolean primary) {
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x308de4a8),
                Ui.shape(this, primary ? Ui.ACCENT : Ui.CONTROL, 5, 0), null));
    }

    private Button compactNavButton(String label, String description, int size) {
        Button button = wheelButton(label, false);
        button.setTextSize(22);
        button.setMinWidth(size);
        button.setMinimumWidth(size);
        button.setMinHeight(size);
        button.setMinimumHeight(size);
        button.setPadding(0, 0, 0, 0);
        button.setContentDescription(description);
        return button;
    }

    private void refreshWheel() {
        if (wheel == null) return;
        int page = library.page();
        int total = library.pageCount();
        String name = library.pageName(page);
        if (groupTitleText != null) groupTitleText.setText(name);
        if (groupIndexText != null) groupIndexText.setText((page + 1) + "/" + total + " ✎");
        boolean canSwitch = total > 1;
        if (prevGroupButton != null) {
            prevGroupButton.setEnabled(canSwitch);
            prevGroupButton.setAlpha(canSwitch ? 1f : 0.42f);
        }
        if (nextGroupButton != null) {
            nextGroupButton.setEnabled(canSwitch);
            nextGroupButton.setAlpha(canSwitch ? 1f : 0.42f);
        }

        Playable[] sounds = library.pageSounds(page);
        wheel.setPage(page, name, sounds);
        int slot = selectedPage == page ? selectedSlot : -1;
        Playable sound = slot >= 0 && slot < sounds.length ? sounds[slot] : null;
        if (sound != null && !sound.id().equals(selectedSoundId)) sound = null;
        updateSelection(slot, sound);
    }

    private void configureWheel() {
        if (wheel == null) return;
        wheel.configure(library.floating.wheelSize(), library.floating.wheelHubPercent(),
                library.floating.wheelControlPercent(), library.floating.position().x() <= 0.5f);
    }

    private void selectSlot(int index) {
        updateSelection(index, library.pageSounds()[index]);
    }

    private void updateSelection(int index, Playable sound) {
        selectedPage = sound == null ? -1 : library.page();
        selectedSlot = sound == null ? -1 : index;
        wheel.setSelectedSlot(sound == null ? -1 : index);
        deleteSlot.setEnabled(sound != null);
        deleteSlot.setAlpha(sound == null ? 0.46f : 1f);
        showSoundParameters(sound);
    }

    private void deleteSelectedSlot() {
        int page = library.page();
        if (selectedPage != page) return;
        Playable[] sounds = library.pageSounds(page);
        if (selectedSlot >= 0 && selectedSlot < sounds.length && sounds[selectedSlot] != null
                && sounds[selectedSlot].id().equals(selectedSoundId)) {
            library.assign(page, selectedSlot, null);
        }
    }

    private EditText dialogInput(String initial, String hint) {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint(hint);
        input.setText(initial);
        input.setSelection(input.getText().length());
        input.setFilters(new InputFilter[] {new InputFilter.LengthFilter(20)});
        return input;
    }

    private FrameLayout wrapDialogInput(EditText input) {
        FrameLayout box = new FrameLayout(this);
        box.setPadding(dp(20), dp(10), dp(20), dp(4));
        box.addView(input, new FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP));
        return box;
    }

    private void showAddGroupDialog() {
        int nextNum = library.pageCount() + 1;
        EditText input = dialogInput("", "自定义组名（留空默认「第" + nextNum + "组」）");
        new AlertDialog.Builder(this)
                .setTitle("新增轮盘组")
                .setView(wrapDialogInput(input))
                .setPositiveButton("创建", (dialog, which) -> {
                    int created = library.addGroup(input.getText().toString());
                    Toast.makeText(this, "已新增并切换到「" + library.pageName(created) + "」",
                            Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showRenameGroupDialog() {
        int page = library.page();
        int total = library.pageCount();
        EditText input = dialogInput(library.customPageName(page),
                "默认：第" + (page + 1) + "组（留空恢复默认）");
        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle("轮盘组名称（第 " + (page + 1) + "/" + total + " 组）")
                .setView(wrapDialogInput(input))
                .setPositiveButton("保存", (dialog, which) -> library.renameGroup(page, input.getText().toString()))
                .setNegativeButton("取消", null);
        if (total > 1) {
            builder.setNeutralButton("删除此组", (dialog, which) -> confirmRemoveGroup(page));
        }
        builder.show();
    }

    private void confirmRemoveGroup(int page) {
        String name = library.pageName(page);
        new AlertDialog.Builder(this)
                .setTitle("删除「" + name + "」？")
                .setMessage("该组内的槽位配置会一并移除，不会删除音效库中的音频文件。")
                .setPositiveButton("删除", (dialog, which) -> {
                    if (library.removeGroup(page)) {
                        Toast.makeText(this, "已删除「" + name + "」", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showSoundParameters(Playable sound) {
        String id = sound == null ? null : sound.id();
        if (TextUtils.equals(id, selectedSoundId) && soundParameters.getChildCount() > 0) return;
        selectedSoundId = id;
        soundParameters.removeAllViews();
        if (sound instanceof SoundSet set) {
            Button edit = wheelButton("编辑播放集", false);
            edit.setOnClickListener(view -> openSet(set));
            Ui.below(soundParameters, edit, 0);
        }
        Ui.below(soundParameters, new SoundSettingsPanel(this, library,
                sound instanceof SoundLibrary.Sound clip ? clip : null), 4);
    }

    private void showSlotList() {
        int page = library.page();
        Playable[] sounds = library.pageSounds(page);
        String[] choices = new String[sounds.length];
        for (int i = 0; i < choices.length; i++) {
            choices[i] = SoundLibrary.slotLabel(i) + "　" + (sounds[i] == null ? "空槽位" : sounds[i].title());
        }
        new AlertDialog.Builder(this).setTitle("管理「" + library.pageName(page) + "」槽位")
                .setItems(choices, (dialog, which) -> assignSlot(page, which))
                .setNegativeButton("关闭", null).show();
    }

    private void assignSlot(int page, int slot) {
        List<Playable> sounds = library.playables();
        String[] choices = new String[sounds.size() + 1];
        choices[0] = "清空槽位";
        for (int i = 0; i < sounds.size(); i++) {
            Playable item = sounds.get(i);
            choices[i + 1] = item instanceof SoundLibrary.Sound clip ? clip.filename() : item.title() + " · 播放集";
        }
        new AlertDialog.Builder(this).setTitle("为" + SoundLibrary.slotLabel(slot) + "选择音效")
                .setItems(choices, (dialog, index) -> library.assign(page, slot, index == 0 ? null : sounds.get(index - 1)))
                .setNegativeButton("取消", null).show();
    }

    private void showLibrary() {
        List<SoundLibrary.Sound> sounds = library.sounds();
        final int rowBg = 0xff1b1b1b;
        final int whiteDivider = 0x33ffffff;

        LinearLayout header = Ui.row(this);
        header.setPadding(dp(16), dp(2), dp(16), dp(4));
        TextView count = Ui.text(this, sounds.size() + " 个音效", 16, Ui.SECONDARY, true);
        if (Build.VERSION.SDK_INT >= 28) count.setAccessibilityHeading(true);
        header.addView(count, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
        Button createSet = compactActionButton("创建播放集", false);
        createSet.setOnClickListener(view -> openSet(library.createSet()));
        header.addView(createSet);
        Button importButton = compactActionButton("导入音频 +", true);
        importButton.setOnClickListener(view -> SoundImport.open(this));
        LinearLayout.LayoutParams importLayout = new LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP);
        importLayout.setMarginStart(dp(8));
        header.addView(importButton, importLayout);
        Ui.below(body, header, 0);

        TextView gestureTip = Ui.text(this, "长按上下拖动可排序 · 长按左滑可显示删除", 12, Ui.SECONDARY, false);
        gestureTip.setPadding(dp(16), 0, dp(16), dp(8));
        Ui.below(body, gestureTip, 0);

        List<SoundSet> sets = library.sets();
        if (!sets.isEmpty()) {
            LinearLayout setsGroup = Ui.column(this);
            setsGroup.setBackgroundColor(rowBg);
            for (int i = 0; i < sets.size(); i++) {
                if (i > 0) addLibraryDivider(setsGroup, whiteDivider);
                SoundSet set = sets.get(i);
                LinearLayout row = Ui.row(this);
                row.setMinimumHeight(dp(56));
                row.setPadding(dp(16), dp(10), dp(12), dp(10));
                row.setClickable(true);
                row.setFocusable(true);
                row.setBackground(new RippleDrawable(
                        ColorStateList.valueOf(0x288de4a8),
                        new ColorDrawable(rowBg),
                        null));
                row.setOnClickListener(view -> {
                    closeOpenDeleteRow();
                    openSet(set);
                });

                LinearLayout labels = Ui.column(this);
                TextView name = Ui.text(this, set.title(), 15, Ui.TEXT, true);
                name.setMaxLines(1);
                name.setEllipsize(TextUtils.TruncateAt.END);
                Ui.below(labels, name, 0);
                Ui.below(labels, Ui.text(this, "播放集 · " + set.playbackMode().label, 12, Ui.ACCENT, false), 2);
                row.addView(labels, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));

                Button preview = compactActionButton("试听", false);
                preview.setContentDescription("试听 " + set.title());
                preview.setOnClickListener(view -> SoundPlayer.play(this, set));
                LinearLayout.LayoutParams previewLp = new LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP);
                previewLp.setMarginStart(dp(8));
                row.addView(preview, previewLp);
                setsGroup.addView(row, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));
            }
            Ui.below(body, setsGroup, 0);
        }

        librarySoundsGroup = Ui.column(this);
        librarySoundsGroup.setBackgroundColor(rowBg);
        librarySoundsGroup.setClipChildren(false);
        librarySoundsGroup.setClipToPadding(false);
        librarySoundHolders.clear();
        openDeleteRow = null;
        for (int i = 0; i < sounds.size(); i++) {
            SoundLibrary.Sound sound = sounds.get(i);
            SoundRowHolder holder = buildSoundRow(sound, i, rowBg, whiteDivider);
            librarySoundHolders.add(holder);
            librarySoundsGroup.addView(holder.container, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));
        }
        Ui.below(body, librarySoundsGroup, sets.isEmpty() ? 0 : 10);

        Button stop = Ui.button(this, "停止播放", false);
        stop.setOnClickListener(view -> SoundPlayer.stop());
        LinearLayout.LayoutParams stopLp = new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP);
        stopLp.topMargin = dp(14);
        stopLp.setMarginStart(dp(16));
        stopLp.setMarginEnd(dp(16));
        body.addView(stop, stopLp);
    }

    private static final class SoundRowHolder {
        final SoundLibrary.Sound sound;
        final FrameLayout container;
        final TextView deleteAction;
        final LinearLayout contentWrap;
        final View topDivider;
        final CenterSweepRow contentRow;

        SoundRowHolder(SoundLibrary.Sound sound, FrameLayout container, TextView deleteAction,
                LinearLayout contentWrap, View topDivider, CenterSweepRow contentRow) {
            this.sound = sound;
            this.container = container;
            this.deleteAction = deleteAction;
            this.contentWrap = contentWrap;
            this.topDivider = topDivider;
            this.contentRow = contentRow;
        }
    }

    private static final class CenterSweepRow extends LinearLayout {
        private final Paint sweepPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private ValueAnimator animator;
        private float progress = -1f;

        CenterSweepRow(Activity context) {
            super(context);
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            setWillNotDraw(false);
        }

        void triggerCenterSweep() {
            if (animator != null) animator.cancel();
            progress = 0f;
            animator = ValueAnimator.ofFloat(0f, 1f);
            animator.setDuration(380);
            animator.setInterpolator(new DecelerateInterpolator(1.5f));
            animator.addUpdateListener(anim -> {
                progress = (float) anim.getAnimatedValue();
                invalidate();
            });
            animator.addListener(new android.animation.AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(android.animation.Animator animation) {
                    progress = -1f;
                    invalidate();
                }

                @Override public void onAnimationCancel(android.animation.Animator animation) {
                    progress = -1f;
                    invalidate();
                }
            });
            animator.start();
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (progress < 0f) return;
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            // Expand from horizontal center outward to both left and right edges, then fade cleanly.
            float expandT = Math.min(1f, progress / 0.68f);
            float fadeT = progress <= 0.35f ? 0f : (progress - 0.35f) / 0.65f;
            int centerAlpha = Math.round(0x42 * (1f - fadeT));
            if (centerAlpha <= 0) return;

            float cx = w / 2f;
            float halfSpan = cx * expandT;
            if (halfSpan <= 1f) return;
            float left = cx - halfSpan;
            float right = cx + halfSpan;

            int coreColor = (centerAlpha << 24) | 0x00ffffff;
            int edgeColor = ((centerAlpha / 3) << 24) | 0x00ffffff;
            sweepPaint.setShader(new LinearGradient(
                    left, 0f, right, 0f,
                    new int[] {edgeColor, coreColor, coreColor, edgeColor},
                    new float[] {0f, 0.14f, 0.86f, 1f},
                    Shader.TileMode.CLAMP));
            canvas.drawRect(left, 0f, right, h, sweepPaint);
        }
    }

    private SoundRowHolder buildSoundRow(SoundLibrary.Sound sound, int index, int rowBg, int whiteDivider) {
        final int deleteWidth = dp(86);
        FrameLayout container = new FrameLayout(this);
        container.setBackgroundColor(rowBg);
        container.setClipChildren(false);
        container.setClipToPadding(false);

        TextView deleteBtn = Ui.text(this, "删除", 14, 0xffffffff, true);
        deleteBtn.setGravity(Gravity.CENTER);
        deleteBtn.setClickable(true);
        deleteBtn.setFocusable(true);
        deleteBtn.setContentDescription("删除 " + sound.title());
        deleteBtn.setBackground(new RippleDrawable(
                ColorStateList.valueOf(0x44ffffff),
                new ColorDrawable(0xffd93b3b),
                null));
        deleteBtn.setOnClickListener(view -> {
            closeOpenDeleteRow();
            confirmRemoval(sound);
        });
        deleteBtn.setVisibility(View.INVISIBLE);
        FrameLayout.LayoutParams delLp = new FrameLayout.LayoutParams(deleteWidth, Ui.MATCH, Gravity.END);
        container.addView(deleteBtn, delLp);

        LinearLayout contentWrap = Ui.column(this);
        contentWrap.setBackgroundColor(rowBg);

        View topDivider = new View(this);
        topDivider.setBackgroundColor(whiteDivider);
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(Ui.MATCH, Math.max(1, dp(0.6f)));
        divLp.setMarginStart(dp(16));
        topDivider.setVisibility(index == 0 ? View.GONE : View.VISIBLE);
        contentWrap.addView(topDivider, divLp);

        CenterSweepRow row = new CenterSweepRow(this);
        row.setMinimumHeight(dp(58));
        row.setPadding(dp(16), dp(10), dp(12), dp(10));
        row.setBackgroundColor(rowBg);
        row.setClickable(true);
        row.setFocusable(true);

        LinearLayout labels = Ui.column(this);
        TextView name = Ui.text(this, sound.title(), 15, Ui.TEXT, false);
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        Ui.below(labels, name, 0);
        Ui.below(labels, Ui.text(this, sound.format() + (sound.bundled() ? " · 内置" : " · 已导入"),
                12, Ui.SECONDARY, false), 2);
        row.addView(labels, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));

        Button preview = compactActionButton("试听", false);
        preview.setContentDescription("试听 " + sound.title());
        preview.setOnClickListener(view -> {
            closeOpenDeleteRow();
            row.triggerCenterSweep();
            SoundPlayer.play(this, sound);
        });
        LinearLayout.LayoutParams previewLp = new LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP);
        previewLp.setMarginStart(dp(8));
        row.addView(preview, previewLp);

        contentWrap.addView(row, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));
        container.addView(contentWrap, new FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP));

        SoundRowHolder holder = new SoundRowHolder(sound, container, deleteBtn, contentWrap, topDivider, row);
        attachLibraryRowGestures(holder, deleteWidth, rowBg);
        return holder;
    }

    private void closeOpenDeleteRow() {
        if (openDeleteRow == null) return;
        SoundRowHolder closing = openDeleteRow;
        openDeleteRow = null;
        closing.contentWrap.animate()
                .translationX(0f)
                .setDuration(160)
                .setInterpolator(new DecelerateInterpolator())
                .withEndAction(() -> closing.deleteAction.setVisibility(View.INVISIBLE))
                .start();
    }

    private void refreshLibraryRowDividers() {
        for (int i = 0; i < librarySoundHolders.size(); i++) {
            librarySoundHolders.get(i).topDivider.setVisibility(i == 0 ? View.GONE : View.VISIBLE);
        }
    }

    private void attachLibraryRowGestures(SoundRowHolder holder, int deleteWidth, int rowBg) {
        final int slop = ViewConfiguration.get(this).getScaledTouchSlop();
        final int longPressTimeout = 280;
        final int MODE_NONE = 0;
        final int MODE_ARMED = 1;
        final int MODE_SWIPE_DELETE = 2;
        final int MODE_REORDER = 3;

        holder.contentRow.setOnTouchListener(new View.OnTouchListener() {
            private int mode = MODE_NONE;
            private float downRawX;
            private float downRawY;
            private float lastRawY;
            private float startContentX;
            private int startScrollY;
            private boolean movedBeforeLongPress;
            private boolean swipeClosingOpen;
            private boolean reordered;
            private int autoScrollDelta;

            private final Runnable triggerLongPress = () -> {
                if (mode != MODE_NONE || movedBeforeLongPress) return;
                mode = MODE_ARMED;
                if (openDeleteRow != null && openDeleteRow != holder) {
                    closeOpenDeleteRow();
                }
                scroll.requestDisallowInterceptTouchEvent(true);
                holder.contentRow.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                holder.container.setElevation(dp(12));
                holder.container.setZ(dp(12));
                holder.contentWrap.setBackground(Ui.shape(MainActivity.this, 0xff242b26, 6, 0x888de4a8));
                holder.contentWrap.animate()
                        .scaleX(1.018f)
                        .scaleY(1.018f)
                        .setDuration(110)
                        .setInterpolator(new DecelerateInterpolator())
                        .start();
            };

            private final Runnable autoScrollTick = new Runnable() {
                @Override public void run() {
                    if (mode != MODE_REORDER || autoScrollDelta == 0 || scroll == null) return;
                    int before = scroll.getScrollY();
                    scroll.scrollBy(0, autoScrollDelta);
                    int after = scroll.getScrollY();
                    if (after != before) {
                        updateReorderPosition(lastRawY);
                        scroll.postOnAnimation(this);
                    }
                }
            };

            @Override public boolean onTouch(View v, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN -> {
                        uiHandler.removeCallbacks(triggerLongPress);
                        mode = MODE_NONE;
                        downRawX = event.getRawX();
                        downRawY = event.getRawY();
                        lastRawY = downRawY;
                        startContentX = holder.contentWrap.getTranslationX();
                        startScrollY = scroll != null ? scroll.getScrollY() : 0;
                        movedBeforeLongPress = false;
                        swipeClosingOpen = (openDeleteRow == holder && startContentX < -dp(4));
                        reordered = false;
                        autoScrollDelta = 0;
                        if (swipeClosingOpen) {
                            scroll.requestDisallowInterceptTouchEvent(true);
                        } else {
                            uiHandler.postDelayed(triggerLongPress, longPressTimeout);
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_MOVE -> {
                        float rawX = event.getRawX();
                        float rawY = event.getRawY();
                        lastRawY = rawY;
                        float dx = rawX - downRawX;
                        float dy = rawY - downRawY;

                        if (swipeClosingOpen) {
                            float nextX = Math.min(0f, Math.max(-deleteWidth, startContentX + dx));
                            holder.contentWrap.setTranslationX(nextX);
                            return true;
                        }

                        if (mode == MODE_NONE) {
                            if (Math.hypot(dx, dy) > slop) {
                                movedBeforeLongPress = true;
                                uiHandler.removeCallbacks(triggerLongPress);
                                return false;
                            }
                            return true;
                        }

                        if (mode == MODE_ARMED) {
                            if (Math.hypot(dx, dy) <= slop) return true;
                            if (dx < 0 && Math.abs(dx) > Math.abs(dy) * 1.15f) {
                                mode = MODE_SWIPE_DELETE;
                                holder.deleteAction.setVisibility(View.VISIBLE);
                                holder.contentWrap.setBackgroundColor(rowBg);
                                holder.contentWrap.animate().scaleX(1f).scaleY(1f).setDuration(90).start();
                                holder.container.setElevation(0f);
                                holder.container.setZ(0f);
                            } else {
                                mode = MODE_REORDER;
                                if (openDeleteRow != null) closeOpenDeleteRow();
                                startScrollY = scroll != null ? scroll.getScrollY() : 0;
                                downRawY = rawY;
                            }
                        }

                        if (mode == MODE_SWIPE_DELETE) {
                            float maxSlide = deleteWidth + dp(10);
                            float nextX = Math.min(0f, Math.max(-maxSlide, startContentX + dx));
                            holder.contentWrap.setTranslationX(nextX);
                            return true;
                        }

                        if (mode == MODE_REORDER) {
                            updateReorderPosition(rawY);
                            updateEdgeAutoScroll(rawY);
                            return true;
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        uiHandler.removeCallbacks(triggerLongPress);
                        stopAutoScroll();
                        scroll.requestDisallowInterceptTouchEvent(false);

                        if (swipeClosingOpen) {
                            boolean keepOpen = event.getActionMasked() == MotionEvent.ACTION_UP
                                    && Math.abs(event.getRawX() - downRawX) > slop
                                    && holder.contentWrap.getTranslationX() < -deleteWidth * 0.55f;
                            if (keepOpen) {
                                snapDeleteOpen();
                            } else {
                                closeOpenDeleteRow();
                            }
                            swipeClosingOpen = false;
                            return true;
                        }

                        if (mode == MODE_NONE) {
                            if (event.getActionMasked() == MotionEvent.ACTION_UP && !movedBeforeLongPress) {
                                if (openDeleteRow != null) {
                                    closeOpenDeleteRow();
                                } else {
                                    v.performClick();
                                    holder.contentRow.triggerCenterSweep();
                                    SoundPlayer.play(MainActivity.this, holder.sound);
                                }
                            }
                            return true;
                        }

                        if (mode == MODE_ARMED) {
                            settleDraggedAppearance(0f, false);
                            mode = MODE_NONE;
                            return true;
                        }

                        if (mode == MODE_SWIPE_DELETE) {
                            if (holder.contentWrap.getTranslationX() <= -deleteWidth * 0.42f) {
                                snapDeleteOpen();
                            } else {
                                holder.contentWrap.animate()
                                        .translationX(0f)
                                        .setDuration(160)
                                        .setInterpolator(new DecelerateInterpolator())
                                        .withEndAction(() -> holder.deleteAction.setVisibility(View.INVISIBLE))
                                        .start();
                                if (openDeleteRow == holder) openDeleteRow = null;
                            }
                            mode = MODE_NONE;
                            return true;
                        }

                        if (mode == MODE_REORDER) {
                            int[] finalTops = computeLibrarySlotTops();
                            int finalSlot = librarySoundHolders.indexOf(holder);
                            float targetTransY = finalSlot >= 0 && finalSlot < finalTops.length
                                    ? finalTops[finalSlot] - holder.container.getTop() : 0f;
                            settleDraggedAppearance(targetTransY, reordered);
                            mode = MODE_NONE;
                            return true;
                        }
                        return true;
                    }
                    default -> {
                        return false;
                    }
                }
            }

            private void snapDeleteOpen() {
                if (openDeleteRow != null && openDeleteRow != holder) closeOpenDeleteRow();
                openDeleteRow = holder;
                holder.deleteAction.setVisibility(View.VISIBLE);
                holder.contentWrap.animate()
                        .translationX(-deleteWidth)
                        .setDuration(160)
                        .setInterpolator(new DecelerateInterpolator())
                        .start();
            }

            private void settleDraggedAppearance(float targetTransY, boolean commitOrder) {
                holder.container.animate()
                        .translationY(targetTransY)
                        .setDuration(180)
                        .setInterpolator(new DecelerateInterpolator())
                        .withEndAction(() -> {
                            holder.container.setElevation(0f);
                            holder.container.setZ(0f);
                            holder.contentWrap.setBackgroundColor(rowBg);
                            if (commitOrder) {
                                commitLibraryReorderViews();
                                persistCurrentLibraryOrder();
                            } else {
                                holder.container.setTranslationY(0f);
                            }
                        })
                        .start();
                holder.contentWrap.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(180)
                        .setInterpolator(new DecelerateInterpolator())
                        .start();
            }

            private void updateReorderPosition(float rawY) {
                int scrollDelta = (scroll != null ? scroll.getScrollY() : 0) - startScrollY;
                float transY = (rawY - downRawY) + scrollDelta;
                holder.container.setTranslationY(transY);
                maybeSwapNeighbors();
            }

            private void updateEdgeAutoScroll(float rawY) {
                if (scroll == null) return;
                int[] loc = new int[2];
                scroll.getLocationOnScreen(loc);
                int topEdge = loc[1] + dp(56);
                int bottomEdge = loc[1] + scroll.getHeight() - dp(56);
                int nextDelta = 0;
                if (rawY < topEdge) {
                    nextDelta = -dp(7);
                } else if (rawY > bottomEdge) {
                    nextDelta = dp(7);
                }
                if (nextDelta != 0 && autoScrollDelta == 0) {
                    autoScrollDelta = nextDelta;
                    scroll.postOnAnimation(autoScrollTick);
                } else {
                    autoScrollDelta = nextDelta;
                }
            }

            private void stopAutoScroll() {
                autoScrollDelta = 0;
                if (scroll != null) scroll.removeCallbacks(autoScrollTick);
            }

            private void maybeSwapNeighbors() {
                if (librarySoundsGroup == null) return;
                int index = librarySoundHolders.indexOf(holder);
                if (index < 0) return;
                float dragCenterY = holder.container.getTop() + holder.container.getTranslationY()
                        + holder.container.getHeight() / 2f;

                boolean changed = false;
                int[] slotTops = computeLibrarySlotTops();
                while (index > 0) {
                    SoundRowHolder above = librarySoundHolders.get(index - 1);
                    float aboveMid = slotTops[index - 1] + above.container.getHeight() / 2f;
                    if (dragCenterY >= aboveMid) break;
                    librarySoundHolders.set(index, above);
                    librarySoundHolders.set(index - 1, holder);
                    index--;
                    slotTops = computeLibrarySlotTops();
                    changed = true;
                }
                while (index < librarySoundHolders.size() - 1) {
                    SoundRowHolder below = librarySoundHolders.get(index + 1);
                    float belowMid = slotTops[index + 1] + below.container.getHeight() / 2f;
                    if (dragCenterY <= belowMid) break;
                    librarySoundHolders.set(index, below);
                    librarySoundHolders.set(index + 1, holder);
                    index++;
                    slotTops = computeLibrarySlotTops();
                    changed = true;
                }
                if (!changed) return;

                reordered = true;
                holder.contentRow.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                for (int i = 0; i < librarySoundHolders.size(); i++) {
                    SoundRowHolder item = librarySoundHolders.get(i);
                    if (item == holder) continue;
                    float targetY = slotTops[i] - item.container.getTop();
                    item.container.animate()
                            .translationY(targetY)
                            .setDuration(190)
                            .setInterpolator(new DecelerateInterpolator())
                            .start();
                }
            }
        });
    }

    private int[] computeLibrarySlotTops() {
        int count = librarySoundHolders.size();
        int[] tops = new int[count];
        int y = 0;
        for (int i = 0; i < count; i++) {
            tops[i] = y;
            y += librarySoundHolders.get(i).container.getHeight();
        }
        return tops;
    }

    private void commitLibraryReorderViews() {
        if (librarySoundsGroup == null) return;
        librarySoundsGroup.removeAllViews();
        for (int i = 0; i < librarySoundHolders.size(); i++) {
            SoundRowHolder item = librarySoundHolders.get(i);
            item.container.animate().cancel();
            item.container.setTranslationY(0f);
            item.topDivider.setVisibility(i == 0 ? View.GONE : View.VISIBLE);
            librarySoundsGroup.addView(item.container, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));
        }
    }

    private void persistCurrentLibraryOrder() {
        List<String> ids = new ArrayList<>(librarySoundHolders.size());
        for (SoundRowHolder holder : librarySoundHolders) {
            ids.add(holder.sound.id());
        }
        suppressOrderRefresh = true;
        try {
            library.reorderSounds(ids);
        } finally {
            suppressOrderRefresh = false;
        }
    }

    private void addLibraryDivider(LinearLayout group, int color) {
        View line = new View(this);
        line.setBackgroundColor(color);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.MATCH, Math.max(1, dp(0.6f)));
        lp.setMarginStart(dp(16));
        group.addView(line, lp);
    }

    private Button compactActionButton(String label, boolean primary) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setIncludeFontPadding(false);
        button.setTextSize(13);
        button.setTextColor(primary ? 0xff0d1117 : Ui.TEXT);
        button.setGravity(Gravity.CENTER);
        button.setMinWidth(dp(48));
        button.setMinimumWidth(dp(48));
        button.setMinHeight(dp(34));
        button.setMinimumHeight(dp(34));
        button.setPadding(dp(10), dp(4), dp(10), dp(4));
        button.setStateListAnimator(null);
        button.setBackground(new RippleDrawable(
                ColorStateList.valueOf(primary ? 0x330d1117 : 0x288de4a8),
                Ui.shape(this, primary ? Ui.ACCENT : Ui.CONTROL, 5, primary ? 0 : Ui.LINE),
                null));
        return button;
    }

    private void confirmRemoval(SoundLibrary.Sound sound) {
        new AlertDialog.Builder(this).setTitle("删除「" + sound.title() + "」？")
                .setMessage("轮盘和播放集里使用这个音效的位置也会清除。")
                .setPositiveButton("删除", (dialog, which) -> {
                    SoundPlayer.stopIfPlaying(sound);
                    library.remove(sound);
                })
                .setNegativeButton("取消", null).show();
    }

    private void openSet(SoundSet set) {
        startActivity(new Intent(this, SoundSetActivity.class).putExtra(SoundSetActivity.SET_ID, set.id()));
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == SoundImport.REQUEST && result == RESULT_OK && data != null) {
            SoundImport.copy(this, library, data, null);
        } else if (settingsPanel != null) {
            settingsPanel.onActivityResult(request);
        }
    }

    private int dp(float value) {
        return Ui.dp(this, value);
    }
}
