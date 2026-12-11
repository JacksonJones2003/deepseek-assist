package com.deepseek.assist;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;

/**
 * Hands a question off to the official DeepSeek app so the conversation lives in that
 * app's history. The app accepts ACTION_PROCESS_TEXT on ShareProxyActivity and prefills
 * a fresh chat composer with the text.
 */
public final class Handoff {
    public static final String PKG = "com.deepseek.chat";
    private static final String SHARE_ACTIVITY = "com.deepseek.chat.ShareProxyActivity";

    private Handoff() {
    }

    public static boolean available(Context c) {
        try {
            c.getPackageManager().getPackageInfo(PKG, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    /** Wraps a transcript so the model knows it is continuing, not starting fresh. */
    public static String thread(String transcript) {
        return "I'm continuing a conversation I had in DeepSeek Assist (a voice assistant on my phone). "
                + "Use this context and continue from my last message below.\n\n"
                + transcript
                + "\n\nContinue from here.";
    }

    /** Returns true if one of the handoff intents was launched. */
    public static boolean send(Context c, String text) {
        if (text == null || text.trim().isEmpty()) return false;
        String body = text.trim();

        // 1. PROCESS_TEXT into ShareProxyActivity — verified to prefill the composer.
        Intent process = new Intent(Intent.ACTION_PROCESS_TEXT);
        process.setType("text/plain");
        process.putExtra(Intent.EXTRA_PROCESS_TEXT, body);
        process.setComponent(new ComponentName(PKG, SHARE_ACTIVITY));
        process.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (launch(c, process)) return true;

        // 2. Plain share, still lands in the DeepSeek app.
        Intent share = new Intent(Intent.ACTION_SEND);
        share.setType("text/plain");
        share.putExtra(Intent.EXTRA_TEXT, body);
        share.setPackage(PKG);
        share.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (launch(c, share)) return true;

        // 3. Last resort: open a new chat.
        Intent view = new Intent(Intent.ACTION_VIEW, Uri.parse("dpsk://chat/new"));
        view.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return launch(c, view);
    }

    private static boolean launch(Context c, Intent i) {
        try {
            c.startActivity(i);
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
