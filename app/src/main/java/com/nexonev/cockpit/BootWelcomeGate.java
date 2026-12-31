package com.nexonev.cockpit;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.SystemClock;
import android.provider.Settings;

import java.io.BufferedReader;
import java.io.FileReader;

/**
 * Guarantees the Welcome animation plays ONLY ONCE per actual TBox hardware boot,
 * never replaying when returning Home from AutoKit/Maps — even if Android Low-RAM LMK killed the process.
 */
public final class BootWelcomeGate {

    private static final String PREFS = "cockpit_boot_gate";
    private static final String KEY_BOOT_COUNT = "last_welcome_boot_count";
    private static final String KEY_BOOT_ID = "last_welcome_boot_id";
    private static final String KEY_LAST_ELAPSED = "last_welcome_elapsed_ms";

    private BootWelcomeGate() {}

    public static boolean consumeWelcomeForThisBoot(Context ctx) {
        SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);

        int bootCount = -1;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            try {
                bootCount = Settings.Global.getInt(ctx.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
            } catch (Exception ignored) {}
        }
        if (bootCount >= 0) {
            int lastCount = sp.getInt(KEY_BOOT_COUNT, Integer.MIN_VALUE);
            if (bootCount == lastCount) return false;
            sp.edit().putInt(KEY_BOOT_COUNT, bootCount).putLong(KEY_LAST_ELAPSED, SystemClock.elapsedRealtime()).commit();
            return true;
        }

        String bootId = readKernelBootId();
        if (bootId != null && !bootId.isEmpty()) {
            String lastId = sp.getString(KEY_BOOT_ID, "");
            if (bootId.equals(lastId)) return false;
            sp.edit().putString(KEY_BOOT_ID, bootId).putLong(KEY_LAST_ELAPSED, SystemClock.elapsedRealtime()).commit();
            return true;
        }

        long nowElapsed = SystemClock.elapsedRealtime();
        long lastElapsed = sp.getLong(KEY_LAST_ELAPSED, Long.MAX_VALUE);
        if (nowElapsed >= lastElapsed) return false;
        sp.edit().putLong(KEY_LAST_ELAPSED, nowElapsed).commit();
        return true;
    }

    private static String readKernelBootId() {
        try (BufferedReader br = new BufferedReader(new FileReader("/proc/sys/kernel/random/boot_id"))) {
            String line = br.readLine();
            return line != null ? line.trim() : null;
        } catch (Throwable ignored) {
            return null;
        }
    }
}
