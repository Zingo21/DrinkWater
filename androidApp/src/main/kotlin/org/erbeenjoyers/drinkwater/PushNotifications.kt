package org.erbeenjoyers.drinkwater

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.erbeenjoyers.drinkwater.api.PushData
import org.erbeenjoyers.drinkwater.client.ApiError

private const val CHANNEL_ID = "friends"
private const val ACTION_CHEERS = "org.erbeenjoyers.drinkwater.CHEERS"

/** Notifications of a friend's drink are tagged with this and the drink's log id, so that cheering can replace one. */
private const val DRINK_TAG = "drink"
private const val PUSH_TAG = "push"

/** How long "You raised a glass" stays after the button did its work. */
private const val CHEERED_TIMEOUT_MS = 5_000L

/**
 * Shows the pushes the server sends as data, which this app asks for when it registers ([AndroidPush.appShowsPush]):
 * unlike a notification that Firebase shows, a friend's drink can then have a Cheers button, which [CheersReceiver]
 * handles without opening the app.
 */
class PushService : FirebaseMessagingService() {
    override fun onMessageReceived(message: RemoteMessage) {
        // Without a body it isn't one of ours to show: a push Firebase showed itself only comes here while the app is
        // open, when the WebSocket has already told the app.
        val body = message.data[PushData.BODY] ?: return
        val title = message.data[PushData.TITLE] ?: getString(R.string.app_name)
        val cheers = Cheers.from(message.data)
        val notification = friendsNotification(this, title, body).apply {
            if (cheers != null) addAction(0, getString(R.string.cheers), cheers.pendingIntent(this@PushService))
        }.build()
        // Without the notification permission this does nothing.
        if (cheers != null) {
            notifications(this).notify(DRINK_TAG, cheers.logId, notification)
        } else {
            notifications(this).notify(PUSH_TAG, (message.messageId ?: body).hashCode(), notification)
        }
    }
}

/** A friend's drink to toast, from a push's data. */
private class Cheers(val friendId: Int, val friendName: String, val logId: Int) {
    fun pendingIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context,
        logId,
        Intent(context, CheersReceiver::class.java)
            .setAction(ACTION_CHEERS)
            .putExtra(PushData.FRIEND_ID, friendId)
            .putExtra(PushData.FRIEND_NAME, friendName)
            .putExtra(PushData.LOG_ID, logId),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    companion object {
        fun from(data: Map<String, String>): Cheers? {
            val friendId = data[PushData.FRIEND_ID]?.toIntOrNull() ?: return null
            val logId = data[PushData.LOG_ID]?.toIntOrNull() ?: return null
            return Cheers(friendId, data[PushData.FRIEND_NAME].orEmpty(), logId)
        }

        fun from(intent: Intent): Cheers? {
            if (intent.action != ACTION_CHEERS) return null
            val friendId = intent.getIntExtra(PushData.FRIEND_ID, -1).takeIf { it >= 0 } ?: return null
            val logId = intent.getIntExtra(PushData.LOG_ID, -1).takeIf { it >= 0 } ?: return null
            return Cheers(friendId, intent.getStringExtra(PushData.FRIEND_NAME).orEmpty(), logId)
        }
    }
}

/**
 * The Cheers button on a friend's drink: raises a glass with the app's session, without opening the app, and puts what
 * came of it in the notification's place.
 */
class CheersReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val cheers = Cheers.from(intent) ?: return
        val result = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val (text, done) = send(context, cheers)
                val notification = friendsNotification(context, context.getString(R.string.app_name), text)
                    .apply { if (done) setTimeoutAfter(CHEERED_TIMEOUT_MS) }
                    .build()
                notifications(context).notify(DRINK_TAG, cheers.logId, notification)
            } finally {
                result.finish()
            }
        }
    }

    /** What to show after trying, and whether the glass was raised (or had been already). */
    private suspend fun send(context: Context, cheers: Cheers): Pair<String, Boolean> {
        val settings = createSecureSettings(context)
        val session = SessionStore(settings).load()
            ?: return context.getString(R.string.cheers_logged_out) to false
        val api = appApi(settings, session.token)
        return try {
            api.cheers(cheers.friendId, cheers.logId)
            context.getString(R.string.cheered, cheers.friendName) to true
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiError) {
            // From another device, or a second tap that got here first: either way it's done.
            if (e.status == HttpStatusCode.Conflict) context.getString(R.string.cheered, cheers.friendName) to true
            else e.message to false
        } catch (e: Exception) {
            context.getString(R.string.cheers_failed) to false
        } finally {
            api.close()
        }
    }
}

private fun notifications(context: Context): NotificationManager =
    context.getSystemService(NotificationManager::class.java)

/** A notification about friends, which opens the app when tapped. */
private fun friendsNotification(context: Context, title: String, text: String): NotificationCompat.Builder {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        notifications(context).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, context.getString(R.string.friends_channel), NotificationManager.IMPORTANCE_DEFAULT),
        )
    }
    val openApp = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
        PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }
    return NotificationCompat.Builder(context, CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_reminder)
        .setContentTitle(title)
        .setContentText(text)
        .setStyle(NotificationCompat.BigTextStyle().bigText(text))
        .setContentIntent(openApp)
        .setAutoCancel(true)
}
