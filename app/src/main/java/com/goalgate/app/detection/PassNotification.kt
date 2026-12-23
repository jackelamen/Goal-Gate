package com.goalgate.app.detection

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.core.app.NotificationCompat
import com.goalgate.app.R
import com.goalgate.app.data.wrapWithLanguage
import com.goalgate.app.ui.MainActivity
import com.goalgate.app.ui.appLabel
import java.text.DateFormat
import java.util.Date

/**
 * The countdown in the notification shade: one silent notification for each
 * running pass ("YouTube, until 14:32", with the time left ticking down) and
 * an "End now" button. Android draws the countdown itself, so GoalGate does
 * not have to wake up every second.
 */
object PassNotification {

    private const val CHANNEL_ID = "time"
    private const val ID = 2

    /** The passes that have a notification right now, by pass id. */
    private var shown = emptySet<String>()

    /** Makes the notifications match [running]. */
    fun update(context: Context, running: List<Pass>) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val ids = running.map { it.id }.toSet()
        for (gone in shown - ids) manager.cancel(gone, ID)
        shown = ids
        if (running.isEmpty() || !Permissions.canPostNotifications(context)) return

        val text = wrapWithLanguage(context)
        manager.createNotificationChannel(
            // LOW: no sound, but visible in the status bar, so the time left is one swipe away.
            NotificationChannel(CHANNEL_ID, text.getString(R.string.pass_channel), NotificationManager.IMPORTANCE_LOW)
        )
        val now = System.currentTimeMillis()
        for (pass in running) {
            val name = when (pass.kind) {
                PassKind.APP -> appLabel(context, pass.packageName ?: "")
                PassKind.BREAK -> text.getString(R.string.pass_break)
                PassKind.DOWNTIME -> text.getString(R.string.pass_downtime)
            }
            val until = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(pass.until))
            val open = PendingIntent.getActivity(context, 0, MainActivity.goalsIntent(context), PendingIntent.FLAG_IMMUTABLE)
            val end = PendingIntent.getActivity(
                context, 0, EndPassActivity.intent(context, pass.id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            manager.notify(
                pass.id, ID,
                NotificationCompat.Builder(context, CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle(text.getString(R.string.pass_notification_title, name, until))
                    .setContentText(text.getString(R.string.pass_notification_text))
                    .setContentIntent(open)
                    .addAction(0, text.getString(R.string.pass_end_now), end)
                    .setOngoing(true)
                    .setSilent(true)
                    .setOnlyAlertOnce(true)
                    .setShowWhen(true)
                    .setWhen(pass.until)
                    .setUsesChronometer(true)
                    .setChronometerCountDown(true)
                    .setTimeoutAfter((pass.until - now).coerceAtLeast(1)) // gone by itself when the time is up
                    .setCategory(NotificationCompat.CATEGORY_STATUS)
                    .build(),
            )
        }
    }
}

/**
 * "End now" on the notification. It never draws anything (Theme.NoDisplay): it
 * ends the pass and, if the user is in that app, takes them to the home screen.
 * It is an Activity because Android does not let a notification button open
 * the home screen from anything else.
 */
class EndPassActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val inside = GateController.endNow(intent.data?.schemeSpecificPart ?: "")
        if (inside) {
            startActivity(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
        finish()
    }

    companion object {
        /** The pass id travels as the Intent's data, so each pass gets its own button. */
        fun intent(context: Context, passId: String): Intent =
            Intent(context, EndPassActivity::class.java)
                .setData(Uri.fromParts("pass", passId, null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
    }
}
