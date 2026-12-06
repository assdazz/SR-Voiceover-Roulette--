package com.srvr.mobile;

import android.content.Context;
import android.os.Binder;
import android.os.Process;
import android.os.RemoteException;
import android.util.Log;

import java.io.BufferedReader;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class ShizukuTouchMonitorService extends ITouchMonitorService.Stub {
    private static final String TAG = "SRVR-TouchMon";
    private static final int MAX_SLOTS = 16;

    private static final int EV_SYN = 0;
    private static final int SYN_REPORT = 0;
    private static final int EV_KEY = 1;
    private static final int BTN_TOUCH = 0x14a;
    private static final int EV_ABS = 3;
    private static final int ABS_X = 0x00;
    private static final int ABS_Y = 0x01;
    private static final int ABS_MT_SLOT = 0x2f;
    private static final int ABS_MT_POSITION_X = 0x35;
    private static final int ABS_MT_POSITION_Y = 0x36;
    private static final int ABS_MT_TRACKING_ID = 0x39;
    private static final int MAX_OPEN_DEVICES = 4;

    private static final Pattern DEVICE_LINE = Pattern.compile("add device \\d+:\\s*(/dev/input/event\\d+)");
    private static final Pattern NAME_LINE = Pattern.compile("name:\\s*\"([^\"]*)\"");
    private static final Pattern AXIS_LINE = Pattern.compile(
            "\\b(0035|0036|0000|0001)\\s*:.*min\\s+(-?\\d+),\\s*max\\s+(-?\\d+)");

    private final Object lock = new Object();
    private final Object callbackLock = new Object();
    private volatile boolean running;
    private volatile Callback callback;
    private volatile String statusInfo = "未启动";
    private volatile long eventCount;
    private final List<FileInputStream> deviceStreams = new ArrayList<>();
    private final List<Thread> readerThreads = new ArrayList<>();

    public ShizukuTouchMonitorService() {}

    private record TouchDevice(String path, String name, int minX, int maxX, int minY, int maxY,
            boolean directProp, boolean multiTouch) {
        boolean valid() {
            return path != null && maxX > minX && maxY > minY;
        }

        boolean excluded() {
            String lower = name == null ? "" : name.toLowerCase(Locale.ROOT);
            return lower.contains("fingerprint") || lower.contains("_fp") || lower.endsWith("fp")
                    || lower.contains("uinput") || lower.contains("virtual")
                    || lower.contains("stylus") || lower.contains("e-pen") || lower.contains("epen")
                    || lower.contains("fpc") || lower.contains("silead")
                    || lower.contains("mouse") || lower.contains("trackpad") || lower.contains("touchpad")
                    || lower.contains("keyboard") || lower.contains("headset") || lower.contains("jack")
                    || lower.contains("gpio-keys") || lower.contains("qpnp_pon");
        }

        int priority() {
            String lower = name == null ? "" : name.toLowerCase(Locale.ROOT);
            int score = 0;
            if (directProp) score += 10;
            if (multiTouch) score += 4;
            if (excluded()) score -= 20;
            if (lower.contains("touchscreen") || lower.contains("touch_screen") || lower.contains("fts_ts")
                    || lower.contains("focaltech") || lower.contains("goodix_ts") || lower.contains("sec_touchscreen")
                    || lower.contains("oplus_touch") || lower.contains("nvts") || lower.contains("novatek")
                    || lower.contains("mtk-tpd") || lower.contains("synaptics") || lower.contains("himax")
                    || lower.contains("ilitek") || lower.contains("xiaomi-touch")) {
                score += 6;
            } else if (lower.contains("touch") || lower.contains("_ts") || lower.endsWith("ts")
                    || lower.contains("fts") || lower.contains("goodix") || lower.contains("focal")
                    || lower.contains("screen")) {
                score += 3;
            }
            return score;
        }
    }

    @Override public String start(Callback callback) {
        long token = Binder.clearCallingIdentity();
        try {
            synchronized (lock) {
                stopLocked();
                this.callback = callback;
                this.eventCount = 0;

                List<TouchDevice> devices = findTouchDevices();
                if (devices.isEmpty()) {
                    statusInfo = "未找到触摸屏输入设备（getevent -p 无有效坐标轴）";
                    return "ERR:" + statusInfo;
                }

                List<TouchDevice> openedDevices = new ArrayList<>();
                String lastOpenError = "";
                for (TouchDevice device : devices) {
                    if (openedDevices.size() >= MAX_OPEN_DEVICES) break;
                    try {
                        FileInputStream stream = new FileInputStream(device.path());
                        deviceStreams.add(stream);
                        openedDevices.add(device);
                    } catch (IOException e) {
                        lastOpenError = device.path() + " (" + e.getMessage() + ")";
                        Log.w(TAG, "Cannot open " + lastOpenError);
                    }
                }
                if (openedDevices.isEmpty()) {
                    statusInfo = "无法打开触摸设备 " + lastOpenError;
                    return "ERR:" + statusInfo;
                }

                running = true;
                StringBuilder summary = new StringBuilder();
                for (int i = 0; i < openedDevices.size(); i++) {
                    TouchDevice dev = openedDevices.get(i);
                    FileInputStream stream = deviceStreams.get(i);
                    if (i > 0) summary.append(" | ");
                    summary.append(dev.path()).append(" (").append(dev.name()).append(") [")
                            .append(dev.minX()).append("..").append(dev.maxX())
                            .append(" x ").append(dev.minY()).append("..").append(dev.maxY()).append("]");
                    Thread t = new Thread(() -> readLoop(dev, stream), "SRVR-TouchEvdev-" + i);
                    t.setDaemon(true);
                    readerThreads.add(t);
                    t.start();
                }
                statusInfo = summary.toString();
                Log.i(TAG, "Touch monitor started: " + statusInfo);
                return "OK:" + statusInfo;
            }
        } finally {
            Binder.restoreCallingIdentity(token);
        }
    }

    @Override public void stop() {
        long token = Binder.clearCallingIdentity();
        try {
            synchronized (lock) {
                stopLocked();
            }
        } finally {
            Binder.restoreCallingIdentity(token);
        }
    }

    @Override public String getStatus() {
        return "running=" + running + " uid=" + Process.myUid()
                + " events=" + eventCount + " device=" + statusInfo;
    }

    @Override public void destroy() {
        long token = Binder.clearCallingIdentity();
        try {
            synchronized (lock) {
                stopLocked();
            }
            System.exit(0);
        } finally {
            Binder.restoreCallingIdentity(token);
        }
    }

    private void stopLocked() {
        running = false;
        callback = null;
        for (FileInputStream stream : deviceStreams) {
            try {
                stream.close();
            } catch (IOException ignored) {}
        }
        deviceStreams.clear();
        for (Thread t : readerThreads) {
            t.interrupt();
            try {
                t.join(250);
            } catch (InterruptedException ignored) {}
        }
        readerThreads.clear();
        statusInfo = "已停止";
    }

    private void readLoop(TouchDevice device, FileInputStream in) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY);
        int structSize = Process.is64Bit() ? 24 : 16;
        int typeOffset = Process.is64Bit() ? 16 : 8;
        byte[] buf = new byte[structSize * 32];
        ByteBuffer bb = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN);

        boolean[] active = new boolean[MAX_SLOTS];
        boolean[] wasActive = new boolean[MAX_SLOTS];
        boolean[] dirty = new boolean[MAX_SLOTS];
        int[] rawX = new int[MAX_SLOTS];
        int[] rawY = new int[MAX_SLOTS];
        int currentSlot = 0;
        boolean sawTrackingId = false;

        float spanX = Math.max(1f, device.maxX() - device.minX());
        float spanY = Math.max(1f, device.maxY() - device.minY());
        if (in == null) return;

        int carry = 0;
        try {
            while (running) {
                int read = in.read(buf, carry, buf.length - carry);
                if (read < 0) break;
                int total = carry + read;
                int offset = 0;
                while (offset + structSize <= total) {
                    int type = bb.getShort(offset + typeOffset) & 0xffff;
                    int code = bb.getShort(offset + typeOffset + 2) & 0xffff;
                    int value = bb.getInt(offset + typeOffset + 4);
                    offset += structSize;

                    if (type == EV_ABS) {
                        if (code == ABS_MT_SLOT) {
                            currentSlot = (value >= 0 && value < MAX_SLOTS) ? value : 0;
                        } else if (code == ABS_MT_TRACKING_ID) {
                            sawTrackingId = true;
                            if (value >= 0) {
                                active[currentSlot] = true;
                                dirty[currentSlot] = true;
                            } else {
                                active[currentSlot] = false;
                                dirty[currentSlot] = true;
                            }
                        } else if (code == ABS_MT_POSITION_X || (!device.multiTouch() && code == ABS_X)) {
                            rawX[currentSlot] = value;
                            dirty[currentSlot] = true;
                        } else if (code == ABS_MT_POSITION_Y || (!device.multiTouch() && code == ABS_Y)) {
                            rawY[currentSlot] = value;
                            dirty[currentSlot] = true;
                        }
                    } else if (type == EV_KEY && code == BTN_TOUCH) {
                        if (value == 0) {
                            for (int s = 0; s < MAX_SLOTS; s++) {
                                if (active[s]) {
                                    active[s] = false;
                                    dirty[s] = true;
                                }
                            }
                        } else if (value == 1 && !sawTrackingId) {
                            active[currentSlot] = true;
                            dirty[currentSlot] = true;
                        }
                    } else if (type == EV_SYN && code == SYN_REPORT) {
                        Callback cb = this.callback;
                        for (int s = 0; s < MAX_SLOTS; s++) {
                            if (!dirty[s] && active[s] == wasActive[s]) continue;
                            float nx = clamp01((rawX[s] - device.minX()) / spanX);
                            float ny = clamp01((rawY[s] - device.minY()) / spanY);
                            int action = -1;
                            if (!wasActive[s] && active[s]) {
                                action = ACTION_DOWN;
                            } else if (wasActive[s] && !active[s]) {
                                action = ACTION_UP;
                            } else if (wasActive[s] && active[s]) {
                                action = ACTION_MOVE;
                            }
                            wasActive[s] = active[s];
                            dirty[s] = false;
                            if (action >= 0 && cb != null) {
                                eventCount++;
                                try {
                                    synchronized (callbackLock) {
                                        cb.onTouchEvent(s, action, nx, ny);
                                    }
                                } catch (RemoteException e) {
                                    Log.w(TAG, "Touch callback disconnected");
                                    running = false;
                                    return;
                                }
                            }
                        }
                    }
                }
                carry = total - offset;
                if (carry > 0) {
                    System.arraycopy(buf, offset, buf, 0, carry);
                }
            }
        } catch (IOException e) {
            if (running) Log.w(TAG, "Touch evdev reader stopped (" + device.path() + "): " + e.getMessage());
        }
    }

    private static float clamp01(float v) {
        if (!Float.isFinite(v)) return 0f;
        return Math.max(0f, Math.min(1f, v));
    }

    private static List<TouchDevice> findTouchDevices() {
        List<TouchDevice> candidates = new ArrayList<>();
        java.lang.Process proc = null;
        try {
            proc = new ProcessBuilder("/system/bin/getevent", "-p").redirectErrorStream(true).start();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(proc.getInputStream()))) {
                String path = null;
                String name = "";
                int mtMinX = 0, mtMaxX = -1, mtMinY = 0, mtMaxY = -1;
                int stMinX = 0, stMaxX = -1, stMinY = 0, stMaxY = -1;
                boolean directProp = false;
                boolean inInputProps = false;
                String line;
                while ((line = reader.readLine()) != null) {
                    Matcher dm = DEVICE_LINE.matcher(line);
                    if (dm.find()) {
                        addIfValid(candidates, path, name, mtMinX, mtMaxX, mtMinY, mtMaxY,
                                stMinX, stMaxX, stMinY, stMaxY, directProp);
                        path = dm.group(1);
                        name = "";
                        mtMinX = 0; mtMaxX = -1; mtMinY = 0; mtMaxY = -1;
                        stMinX = 0; stMaxX = -1; stMinY = 0; stMaxY = -1;
                        directProp = false;
                        inInputProps = false;
                        continue;
                    }
                    if (path == null) continue;
                    String trimmed = line.trim();
                    if (trimmed.startsWith("input props:")) {
                        inInputProps = true;
                        if (trimmed.contains("INPUT_PROP_DIRECT")) directProp = true;
                        continue;
                    }
                    if (inInputProps) {
                        if (trimmed.contains("INPUT_PROP_DIRECT") || "0001".equals(trimmed)) {
                            directProp = true;
                        }
                        if (trimmed.endsWith(":")) inInputProps = false;
                    }
                    Matcher nm = NAME_LINE.matcher(line);
                    if (nm.find()) {
                        name = nm.group(1);
                        continue;
                    }
                    Matcher am = AXIS_LINE.matcher(line);
                    if (am.find()) {
                        String code = am.group(1);
                        int min = Integer.parseInt(am.group(2));
                        int max = Integer.parseInt(am.group(3));
                        if ("0035".equals(code)) {
                            mtMinX = min;
                            mtMaxX = max;
                        } else if ("0036".equals(code)) {
                            mtMinY = min;
                            mtMaxY = max;
                        } else if ("0000".equals(code)) {
                            stMinX = min;
                            stMaxX = max;
                        } else if ("0001".equals(code)) {
                            stMinY = min;
                            stMaxY = max;
                        }
                    }
                }
                addIfValid(candidates, path, name, mtMinX, mtMaxX, mtMinY, mtMaxY,
                        stMinX, stMaxX, stMinY, stMaxY, directProp);
            }
            proc.waitFor();
        } catch (Throwable t) {
            Log.w(TAG, "getevent -p failed", t);
        } finally {
            if (proc != null) proc.destroy();
        }

        List<TouchDevice> preferred = new ArrayList<>();
        for (TouchDevice dev : candidates) {
            if (!dev.excluded()) preferred.add(dev);
        }
        List<TouchDevice> result = preferred.isEmpty() ? candidates : preferred;
        result.sort((a, b) -> Integer.compare(b.priority(), a.priority()));
        return result;
    }

    private static void addIfValid(List<TouchDevice> list, String path, String name,
            int mtMinX, int mtMaxX, int mtMinY, int mtMaxY,
            int stMinX, int stMaxX, int stMinY, int stMaxY, boolean directProp) {
        if (path == null) return;
        TouchDevice mt = new TouchDevice(path, name, mtMinX, mtMaxX, mtMinY, mtMaxY, directProp, true);
        if (mt.valid()) {
            list.add(mt);
            return;
        }
        TouchDevice st = new TouchDevice(path, name, stMinX, stMaxX, stMinY, stMaxY, directProp, false);
        if (st.valid() && directProp) {
            list.add(st);
        }
    }
}
