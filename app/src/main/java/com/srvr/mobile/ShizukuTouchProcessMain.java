package com.srvr.mobile;

import android.os.IBinder;
import android.os.RemoteException;
import android.util.Base64;

import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

/**
 * Standalone UID 2000 entry point launched directly via IShizukuService.newProcess() + app_process.
 * Completely bypasses Shizuku.bindUserService() / ShizukuProvider reverse callbacks (which can hang
 * on Android 16 + Shizuku 13.6.x), reusing ShizukuTouchMonitorService's evdev parser and streaming
 * normalized touch events over stdout with minimal latency.
 */
public final class ShizukuTouchProcessMain {
    private static final Object OUT_LOCK = new Object();
    private static PrintStream protoOut;

    private ShizukuTouchProcessMain() {}

    public static void main(String[] args) {
        // Reserve original stdout exclusively for protocol lines; redirect stray logs to stderr.
        protoOut = System.out;
        System.setOut(System.err);

        ShizukuTouchMonitorService service = new ShizukuTouchMonitorService();
        ITouchMonitorService.Callback callback = new ITouchMonitorService.Callback() {
            @Override public void onTouchEvent(int slot, int action, float normX, float normY)
                    throws RemoteException {
                synchronized (OUT_LOCK) {
                    protoOut.print("E:");
                    protoOut.print(slot);
                    protoOut.print(':');
                    protoOut.print(action);
                    protoOut.print(':');
                    protoOut.print(normX);
                    protoOut.print(':');
                    protoOut.println(normY);
                    protoOut.flush();
                    if (protoOut.checkError()) {
                        throw new RemoteException("Direct touch stdout pipe closed");
                    }
                }
            }

            @Override public IBinder asBinder() {
                return null;
            }
        };

        String res;
        try {
            res = service.start(callback);
        } catch (Throwable t) {
            res = "ERR:" + t.getClass().getSimpleName() + ": " + t.getMessage();
        }

        if (res == null || !res.startsWith("OK:")) {
            sendEncoded("ERR", res == null ? "ERR:null" : res);
            service.stop();
            System.exit(1);
            return;
        }

        sendEncoded("OK", res);

        // Keep alive until client closes stdin or sends Q; also supports TAP:<nx>:<ny> for automated pipeline self-test.
        try (java.io.BufferedReader in = new java.io.BufferedReader(
                new java.io.InputStreamReader(System.in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = in.readLine()) != null) {
                String cmd = line.trim();
                if ("Q".equalsIgnoreCase(cmd)) {
                    service.stop();
                    System.exit(0);
                    return;
                }
                if (cmd.startsWith("TAP:")) {
                    String[] parts = cmd.split(":");
                    if (parts.length == 3) {
                        try {
                            float nx = Float.parseFloat(parts[1]);
                            float ny = Float.parseFloat(parts[2]);
                            callback.onTouchEvent(0, ITouchMonitorService.ACTION_DOWN, nx, ny);
                            try {
                                Thread.sleep(50);
                            } catch (InterruptedException ignored) {}
                            callback.onTouchEvent(0, ITouchMonitorService.ACTION_UP, nx, ny);
                        } catch (NumberFormatException ignored) {}
                    }
                }
            }
        } catch (Throwable ignored) {
        } finally {
            try {
                service.stop();
            } catch (Throwable ignored) {}
            System.exit(0);
        }
    }

    private static void sendEncoded(String tag, String text) {
        String b64 = Base64.encodeToString(text.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
        synchronized (OUT_LOCK) {
            protoOut.println(tag + ":" + b64);
            protoOut.flush();
        }
    }
}
