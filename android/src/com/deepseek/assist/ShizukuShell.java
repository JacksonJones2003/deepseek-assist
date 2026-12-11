package com.deepseek.assist;

import android.content.pm.PackageManager;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Method;

/** Runs shell commands through Shizuku (system dark mode and other secure settings). */
public final class ShizukuShell {
    private ShizukuShell() {
    }

    public static boolean ready() {
        try {
            return rikka.shizuku.Shizuku.pingBinder();
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean granted() {
        try {
            return rikka.shizuku.Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    public static void request(int code) {
        try {
            rikka.shizuku.Shizuku.requestPermission(code);
        } catch (Throwable ignored) {
        }
    }

    public static String run(String command) {
        if (!ready()) return "Shizuku isn't running.";
        if (!granted()) return "Grant Shizuku access to DeepSeek Assist.";
        try {
            Method method = rikka.shizuku.Shizuku.class.getDeclaredMethod(
                    "newProcess", String[].class, String[].class, String.class);
            method.setAccessible(true);
            Process process = (Process) method.invoke(null,
                    new String[]{"sh", "-c", command}, null, null);
            StringBuilder out = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (out.length() > 0) out.append('\n');
                    out.append(line);
                }
            }
            process.waitFor();
            return out.toString().trim();
        } catch (Throwable t) {
            return "Shizuku command failed: " + t.getMessage();
        }
    }
}
