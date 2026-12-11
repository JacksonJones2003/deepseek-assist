package com.deepseek.assist;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

/** Tiny launcher entry that opens the assistant popup, for Key Mapper's Launch app action. */
public class PopupLauncherActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            startActivity(new Intent(this, AssistActivity.class)
                    .setAction("com.deepseek.assist.SHOW")
                    .putExtra("mode", "voice")
                    .putExtra("intro", true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP));
        } catch (Throwable ignored) {
        }
        finish();
    }
}
