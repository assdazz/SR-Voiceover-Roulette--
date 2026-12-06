package com.srvr.mobile;

import android.content.Context;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;
import android.os.Process;
import android.os.RemoteException;
import android.util.Base64;
import android.util.Log;

import java.io.BufferedReader;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import moe.shizuku.server.IRemoteProcess;
import moe.shizuku.server.IShizukuService;
import rikka.shizuku.Shizuku;

/**
 * Client-side direct Shizuku.newProcess() channel for passthrough evdev touch monitoring.
 * Avoids Shizuku.bindUserService() hangs on Android 16 + Shizuku 13.6.x.
 */
final class DirectProcessTouchClient {
    private static final String TAG = "SRVR-DirectTouch";
    private static final long START_TIMEOUT_MS = 4500L;

    interface EventListener {
        void onTouchEvent(int slot, int action, float normX, float normY);
    }

    interface DisconnectListener {
        void onDisconnected(String reason);
    }

    static final class LaunchException extends IOException {
        final boolean deviceRejected;

        LaunchException(String message, boolean deviceRejected) {
            super(message);
            this.deviceRejected = deviceRejected;
        }

        LaunchException(String message, Throwable cause) {
            super(message, cause);
            this.deviceRejected = false;
        }
    }

    private final IRemoteProcess remoteProcess;
    private final ParcelFileDescriptor stdinFd;
    private final FileOutputStream stdinOut;
    private final Object stdinLock = new Object();
    private final ParcelFileDescriptor stdoutFd;
    private final ParcelFileDescriptor stderrFd;
    private final EventListener eventListener;
    private final DisconnectListener disconnectListener;

    private final CountDownLatch startLatch = new CountDownLatch(1);
    private final AtomicReference<String> startOk = new AtomicReference<>();
    private final AtomicReference<String> startErr = new AtomicReference<>();
    private final StringBuilder stderrLog = new StringBuilder();
    private final Object stderrLock = new Object();

    private volatile boolean closed;
    private volatile String startInfo = "";

    static DirectProcessTouchClient launch(Context app, EventListener eventListener,
            DisconnectListener disconnectListener) throws LaunchException {
        IBinder binder = Shizuku.getBinder();
        if (binder == null || !binder.pingBinder()) {
            throw new LaunchException("Shizuku Binder 不可用", false);
        }
        IShizukuService shizuku = IShizukuService.Stub.asInterface(binder);
        if (shizuku == null) {
            throw new LaunchException("无法获取 IShizukuService", false);
        }
        String apkPath = app.getApplicationInfo().sourceDir;
        String shellCmd = "export CLASSPATH=" + shellQuote(apkPath)
                + "; exec /system/bin/app_process /system/bin " + ShizukuTouchProcessMain.class.getName();
        IRemoteProcess proc;
        try {
            proc = shizuku.newProcess(new String[]{"/system/bin/sh", "-c", shellCmd}, null, null);
        } catch (Throwable t) {
            throw new LaunchException("Shizuku.newProcess 调用失败：" + t.getMessage(), t);
        }
        if (proc == null) {
            throw new LaunchException("Shizuku.newProcess 返回空进程", false);
        }

        DirectProcessTouchClient client = new DirectProcessTouchClient(proc, eventListener, disconnectListener);
        boolean completed;
        try {
            completed = client.startLatch.await(START_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            client.destroy();
            throw new LaunchException("直连触控监听启动被中断", false);
        }

        String ok = client.startOk.get();
        if (completed && ok != null && !client.closed) {
            client.startInfo = ok;
            return client;
        }

        String devErr = client.startErr.get();
        String stderr = client.stderrSummary();
        client.destroy();
        if (devErr != null && !devErr.isEmpty()) {
            String clean = devErr.startsWith("ERR:") ? devErr.substring(4) : devErr;
            throw new LaunchException(clean, true);
        }
        String msg = completed ? "直连触控监听进程异常退出" : "直连触控监听启动超时";
        if (!stderr.isEmpty()) msg += "：" + stderr;
        throw new LaunchException(msg, false);
    }

    private DirectProcessTouchClient(IRemoteProcess proc, EventListener eventListener,
            DisconnectListener disconnectListener) throws LaunchException {
        this.remoteProcess = proc;
        this.eventListener = eventListener;
        this.disconnectListener = disconnectListener;
        try {
            this.stdinFd = proc.getOutputStream();
            this.stdinOut = stdinFd != null ? new FileOutputStream(stdinFd.getFileDescriptor()) : null;
            this.stdoutFd = proc.getInputStream();
            this.stderrFd = proc.getErrorStream();
        } catch (RemoteException e) {
            throw new LaunchException("无法获取远端进程管道：" + e.getMessage(), e);
        }
        if (stdoutFd == null) {
            throw new LaunchException("远端进程输出管道为空", false);
        }

        Thread outReader = new Thread(this::readStdoutLoop, "SRVR-DirectTouchOut");
        outReader.setDaemon(true);
        outReader.start();

        if (stderrFd != null) {
            Thread errReader = new Thread(this::readStderrLoop, "SRVR-DirectTouchErr");
            errReader.setDaemon(true);
            errReader.start();
        }
    }

    String startInfo() {
        return startInfo;
    }

    boolean sendSimulatedTap(float rawNormX, float rawNormY) {
        if (closed || stdinOut == null) return false;
        synchronized (stdinLock) {
            try {
                String cmd = "TAP:" + rawNormX + ":" + rawNormY + "\n";
                stdinOut.write(cmd.getBytes(StandardCharsets.UTF_8));
                stdinOut.flush();
                return true;
            } catch (IOException e) {
                Log.w(TAG, "sendSimulatedTap failed", e);
                return false;
            }
        }
    }

    private void readStdoutLoop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY);
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(new FileInputStream(stdoutFd.getFileDescriptor()), StandardCharsets.UTF_8), 4096)) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.startsWith("E:")) {
                    dispatchEventLine(line);
                } else if (line.startsWith("OK:")) {
                    startOk.set(decodeB64(line.substring(3)));
                    startLatch.countDown();
                } else if (line.startsWith("ERR:")) {
                    startErr.set(decodeB64(line.substring(4)));
                    startLatch.countDown();
                }
            }
        } catch (Throwable t) {
            if (!closed) {
                Log.w(TAG, "DirectTouch stdout closed", t);
            }
        } finally {
            startLatch.countDown();
            if (!closed) {
                closed = true;
                String err = stderrSummary();
                String reason = err.isEmpty() ? "Shizuku 直连触控监听进程已退出" : "直连触控监听退出：" + err;
                if (disconnectListener != null && startOk.get() != null) {
                    disconnectListener.onDisconnected(reason);
                }
            }
        }
    }

    private void dispatchEventLine(String line) {
        if (closed || eventListener == null) return;
        // Format: E:<slot>:<action>:<normX>:<normY>
        int p1 = line.indexOf(':', 2);
        if (p1 < 0) return;
        int p2 = line.indexOf(':', p1 + 1);
        if (p2 < 0) return;
        int p3 = line.indexOf(':', p2 + 1);
        if (p3 < 0) return;
        try {
            int slot = Integer.parseInt(line.substring(2, p1));
            int action = Integer.parseInt(line.substring(p1 + 1, p2));
            float nx = Float.parseFloat(line.substring(p2 + 1, p3));
            float ny = Float.parseFloat(line.substring(p3 + 1));
            eventListener.onTouchEvent(slot, action, nx, ny);
        } catch (NumberFormatException ignored) {}
    }

    private void readStderrLoop() {
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(new FileInputStream(stderrFd.getFileDescriptor()), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                Log.w(TAG, "[stderr] " + line);
                synchronized (stderrLock) {
                    if (stderrLog.length() > 1000) {
                        stderrLog.delete(0, stderrLog.length() - 700);
                    }
                    if (stderrLog.length() > 0) stderrLog.append('\n');
                    stderrLog.append(line);
                }
            }
        } catch (Throwable ignored) {}
    }

    private String stderrSummary() {
        synchronized (stderrLock) {
            return stderrLog.toString().trim();
        }
    }

    void destroy() {
        closed = true;
        synchronized (stdinLock) {
            if (stdinOut != null) {
                try {
                    stdinOut.write("Q\n".getBytes(StandardCharsets.UTF_8));
                    stdinOut.flush();
                } catch (Throwable ignored) {}
                closeQuietly(stdinOut);
            }
            closeQuietly(stdinFd);
        }
        closeQuietly(stdoutFd);
        closeQuietly(stderrFd);
        try {
            remoteProcess.destroy();
        } catch (Throwable ignored) {}
    }

    private static String decodeB64(String b64) {
        try {
            return new String(Base64.decode(b64, Base64.DEFAULT), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return b64;
        }
    }

    private static String shellQuote(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }

    private static void closeQuietly(java.io.Closeable c) {
        if (c == null) return;
        try {
            c.close();
        } catch (Throwable ignored) {}
    }
}
