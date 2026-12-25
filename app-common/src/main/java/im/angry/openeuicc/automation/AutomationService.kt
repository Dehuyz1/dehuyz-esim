package im.angry.openeuicc.automation

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.PowerManager
import android.util.Log
import android.widget.Toast
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import im.angry.openeuicc.common.R
import im.angry.openeuicc.service.EuiccChannelManagerService
import im.angry.openeuicc.util.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Bind to the service that owns the card, for components which are not activities. */
suspend fun <T> Context.withEuiccService(block: suspend (EuiccChannelManagerService) -> T): T {
    val intent = Intent(this, EuiccChannelManagerService::class.java)
    val (binder, unbind) = bindServiceSuspended(intent, Context.BIND_AUTO_CREATE)
    return try {
        block((binder as EuiccChannelManagerService.LocalBinder).service)
    } finally {
        unbind()
    }
}

/**
 * Runs commands one after another. Not exported: whoever starts it has already checked that the
 * command may be run.
 */
class AutomationService : LifecycleService() {
    companion object {
        private const val TAG = "AutomationService"
        private const val CHANNEL_ID = "automation"
        private const val FOREGROUND_ID = 1001

        private const val EXTRA_COMMAND = "command"
        private const val EXTRA_HOST = "host"
        private const val EXTRA_COMPLETION = "completion"
        private const val EXTRA_BY_USER = "by_user"

        private const val MAX_RUN_MILLIS = 10 * 60_000L

        /** A command is through, so whatever is on the screen may be out of date. */
        val finished = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

        /** For commands from our own screens; the result is shown to the user. */
        fun startByUser(context: Context, command: AutomationCommand) = context.startForegroundService(
            Intent(context, AutomationService::class.java)
                .putExtra(EXTRA_COMMAND, command.toBundle())
                .putExtra(EXTRA_BY_USER, true)
        )

        /** For commands from macros; the result goes back to the macro app if it is waiting for it. */
        fun startByMacro(context: Context, command: AutomationCommand, host: String?, completion: String?) =
            context.startForegroundService(
                Intent(context, AutomationService::class.java)
                    .putExtra(EXTRA_COMMAND, command.toBundle())
                    .putExtra(EXTRA_HOST, host)
                    .putExtra(EXTRA_COMPLETION, completion)
            )
    }

    private val mutex = Mutex()
    private var replacing = false

    override fun onCreate() {
        super.onCreate()
        NotificationManagerCompat.from(this).createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_LOW)
                .setName(getString(R.string.automation_notification_channel))
                .build()
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        startForeground(
            FOREGROUND_ID,
            NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_sim)
                .setContentTitle(getString(R.string.automation_running))
                .setOngoing(true)
                .build()
        )
        val isReplace = intent?.getBundleExtra(EXTRA_COMMAND)?.getString(AutomationCommand.EXTRA_ACTION) ==
            AutomationCommand.Action.REPLACE.name
        // The signal drops while replacing. A macro reacting to that must not buy yet another eSIM.
        val refused = isReplace && replacing
        if (isReplace) replacing = true
        lifecycleScope.launch {
            if (refused) {
                report(intent!!, AutomationException.BUSY, emptyMap())
            } else try {
                mutex.withLock { if (intent != null) handle(intent) }
            } finally {
                if (isReplace) replacing = false
            }
            // Only stops once the last command is through. A refused one must not take the running one down.
            mutex.withLock { stopSelfResult(startId) }
        }
        return START_NOT_STICKY
    }

    private suspend fun handle(intent: Intent) {
        val byUser = intent.getBooleanExtra(EXTRA_BY_USER, false)
        var error = ""
        // Waiting for the server or for a network must go on with the screen off
        val wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "openeuicc:automation")
        wakeLock.acquire(MAX_RUN_MILLIS)
        val result = try {
            val extras = intent.getBundleExtra(EXTRA_COMMAND) ?: Bundle.EMPTY
            val command = AutomationCommand.parse(extras.getString(AutomationCommand.EXTRA_ACTION), extras)
            withEuiccService { AutomationEngine(this, it).run(command, deleteConfirmed = byUser) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Command failed", e)
            error = e.message ?: e.javaClass.simpleName
            emptyMap()
        } finally {
            if (wakeLock.isHeld) wakeLock.release()
        }
        report(intent, error, result)
    }

    private suspend fun report(intent: Intent, error: String, result: Map<String, String>) {
        finished.tryEmit(Unit)
        // While waiting for a confirmation, its dialog says all there is to say
        if (intent.getBooleanExtra(EXTRA_BY_USER, false) && error != AutomationException.WAITING_CONFIRMATION) {
            val text = when (error) {
                "" -> getString(R.string.automation_done)
                AutomationException.NEW_NO_SERVICE -> getString(R.string.replace_no_service)
                else -> getString(R.string.automation_failed, error)
            }
            Toast.makeText(this, text, Toast.LENGTH_LONG).show()
        }

        val completion = intent.getStringExtra(EXTRA_COMPLETION)
        val host = intent.getStringExtra(EXTRA_HOST)
        if (completion != null && host != null) {
            val ok = error.isEmpty() || error == AutomationException.WAITING_CONFIRMATION
            PluginProtocol.signalFinish(
                this, completion, host,
                if (ok) PluginProtocol.RESULT_OK else PluginProtocol.RESULT_FAILED,
                outputVariables(error) + result
            )
        }
        profileEvents.requestQueries(null)
    }
}
