package com.deepseek.assist

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.google.home.ForcePermissionFlow
import com.google.home.PermissionsResultStatus
import com.google.home.PermissionsState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Shows Google's one-time consent screen where the user picks which Google Home devices the
 * assistant may control. Invisible itself. If a smart-home request was waiting, it runs once
 * access is granted.
 */
class HomeSetupActivity : ComponentActivity() {
    private var owner = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val client = HomeApi.client(this)
        // Must be registered before the activity starts.
        client.registerActivityResultCallerForPermissions(this)
        val pending = intent.getStringExtra(EXTRA_PENDING)
        val force = intent.getBooleanExtra(EXTRA_FORCE, false)
        if (!running.compareAndSet(false, true)) {
            // Google's screen is already up from an earlier request; don't stack another.
            Log.i(TAG, "consent flow already running")
            finish()
            return
        }
        owner = true
        lifecycleScope.launch {
            val result = try {
                client.requestPermissions(
                    if (force) ForcePermissionFlow.FORCE_LAUNCH else ForcePermissionFlow.DO_NOT_FORCE_LAUNCH)
            } catch (e: CancellationException) {
                running.set(false)
                Log.w(TAG, "consent flow interrupted", e)
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "permission flow failed", e)
                null
            }
            running.set(false)
            val app = applicationContext
            Log.i(TAG, "permission result ${result?.status} ${result?.errorMessage ?: ""}")
            when (result?.status) {
                PermissionsResultStatus.SUCCESS -> {
                    // Google's permission state can lag the result by a moment; wait for it so the
                    // pending request doesn't ask for access a second time.
                    withTimeoutOrNull(8_000) {
                        client.hasPermissions().first { it == PermissionsState.GRANTED }
                    }
                    StatusToast.done(app, "Google Home connected")
                    if (pending != null) {
                        Thread({
                            try {
                                Tools.run(app, Prefs(app), "smart_home", JSONObject(pending))
                            } catch (t: Throwable) {
                                Log.w(TAG, "pending smart-home request failed", t)
                            }
                        }, "smart-home-pending").start()
                    }
                }
                PermissionsResultStatus.CANCELLED -> StatusToast.error(app, "Google Home access wasn't granted")
                else -> StatusToast.error(app, "Google Home setup failed" +
                        (result?.errorMessage?.let { ": $it" } ?: ""))
            }
            finish()
        }
    }

    override fun onDestroy() {
        // Only the instance that started Google's screen may clear the flag.
        if (owner && isFinishing) running.set(false)
        super.onDestroy()
    }

    companion object {
        private const val TAG = "HomeSetup"
        private const val EXTRA_PENDING = "pending"
        private const val EXTRA_FORCE = "force"
        private val running = AtomicBoolean(false)

        /** Opens the consent screen; [pending] is smart_home args to run afterwards (may be null). */
        @JvmStatic
        fun start(ctx: Context, pending: JSONObject?, force: Boolean) {
            val i = Intent(ctx, HomeSetupActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(EXTRA_FORCE, force)
            if (pending != null) i.putExtra(EXTRA_PENDING, pending.toString())
            ctx.startActivity(i)
        }
    }
}
