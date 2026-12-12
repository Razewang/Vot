package si.tianze.dotvoice

import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.app.ActivityManager
import android.app.ActivityOptions
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import moe.shizuku.server.IShizukuService
import rikka.shizuku.Shizuku

internal data class ReturnPoint(val owner: String, val task: Int = -1, val home: Boolean = false) {
    fun putInto(intent: Intent) {
        intent.putExtra("originPackage", owner).putExtra("originTask", task).putExtra("originHome", home)
    }

    companion object {
        fun from(intent: Intent): ReturnPoint? {
            val owner = intent.getStringExtra("originPackage") ?: return null
            return ReturnPoint(owner, intent.getIntExtra("originTask", -1), intent.getBooleanExtra("originHome", false))
        }

        private val taskInfo = Regex("""task=Task\{[^}]*?#(\d+)\s+type=(\w+)""")

        fun parse(lines: Sequence<String>): ReturnPoint? {
            var owner: String? = null
            for (line in lines.take(20)) {
                val text = line.trimStart()
                if (text.startsWith("packageName=")) owner = text.substringAfter('=').substringBefore(' ')
                val task = taskInfo.find(text) ?: continue
                val id = task.groupValues[1].toIntOrNull() ?: return null
                val type = task.groupValues[2]
                if (type != "home" && type != "standard") return null
                val pkg = owner?.takeIf { it.isNotBlank() } ?: return null
                return ReturnPoint(pkg, id, type == "home")
            }
            return null
        }
    }
}

internal object CallReturn {
    private const val TAG = "DotReturn"

    private suspend fun top(): ReturnPoint? = withContext(Dispatchers.IO) {
        try {
            if (!Shizuku.pingBinder() || Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED)
                return@withContext null
            val api = IShizukuService.Stub.asInterface(Shizuku.getBinder()) ?: return@withContext null
            val process = api.newProcess(arrayOf("/system/bin/dumpsys", "-t", "1", "activity", "top-resumed"), null, null)
            try {
                ParcelFileDescriptor.AutoCloseInputStream(process.inputStream).bufferedReader()
                    .useLines { ReturnPoint.parse(it) }
            } finally {
                process.destroy()
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun homeIntent() = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)

    suspend fun capture(context: Context, fallback: String?): ReturnPoint? {
        val previous = top() ?: fallback?.let {
            val launcher = homeIntent().resolveActivity(context.packageManager)?.packageName
            ReturnPoint(it, home = it == launcher)
        } ?: return null
        if (previous.owner == CHATGPT || previous.owner == "com.android.systemui" || previous.owner == "android") return null
        if (BuildConfig.DEBUG) Log.d(TAG, "Remembered home=${previous.home} exact=${previous.task >= 0}")
        return previous
    }

    fun launch(context: Activity, target: Intent, returning: Boolean) {
        if (!returning) {
            context.startActivity(target)
            return
        }
        val options = if (CallSettings.smallLaunchEnabled(context) &&
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_FREEFORM_WINDOW_MANAGEMENT)) {
            val dm = context.resources.displayMetrics
            val width = dm.widthPixels
            val height = dm.heightPixels
            val rect = Rect(width / 4, height / 5, width * 3 / 4, height * 4 / 5)
            // Ask the system for a compact launch. A device that ignores freeform
            // bounds may still honor the native scale-up transition.
            ActivityOptions.makeScaleUpAnimation(context.window.decorView,
                rect.left, rect.top, rect.width(), rect.height()).apply { launchBounds = rect }
        } else {
            target.addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
            ActivityOptions.makeBasic()
        }
        try {
            context.startActivity(target, options.toBundle())
        } catch (_: IllegalArgumentException) {
            context.startActivity(target)
        } catch (_: SecurityException) {
            context.startActivity(target)
        }
    }

    private fun stillAllowed(app: Context) = CallSettings.autoReturnEnabled(app) &&
        OfficialCall.state.value.inConversation &&
        app.getSystemService(PowerManager::class.java).isInteractive &&
        !app.getSystemService(KeyguardManager::class.java).isKeyguardLocked

    private suspend fun currentOwner() = top()?.owner ?: DotDialService.instance?.foregroundPackage()

    suspend fun restore(app: Context, previous: ReturnPoint) {
        // The notification is posted by ChatGPT after taking over the call.
        delay(150)
        if (!stillAllowed(app) || currentOwner() != CHATGPT || !stillAllowed(app)) return
        if (previous.home) {
            if (DotDialService.instance?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME) != true)
                app.startActivity(homeIntent())
            if (BuildConfig.DEBUG) Log.d(TAG, "Returned home")
            return
        }
        if (previous.task >= 0) {
            runCatching { app.getSystemService(ActivityManager::class.java).moveTaskToFront(previous.task, 0) }
            delay(360)
            if (!stillAllowed(app) || currentOwner() != CHATGPT) {
                if (BuildConfig.DEBUG) Log.d(TAG, "Task switch finished")
                return
            }
        }
        if (!stillAllowed(app)) return
        // Reopen only a standard launcher entry, never replay a deep link or a document intent.
        val intent = app.packageManager.getLaunchIntentForPackage(previous.owner) ?: return
        if (intent.component?.packageName != previous.owner) return
        app.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
        if (BuildConfig.DEBUG) Log.d(TAG, "Requested launcher fallback")
    }
}
