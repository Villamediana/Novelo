package com.villamediana.novelo

import com.villamediana.novelo.settings.t
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context

object Notifications {
    const val CHANNEL_REMIND = "remind"
    const val CHANNEL_CHECKIN = "checkin"
    const val CHANNEL_MIC = "mic"
    const val CHANNEL_UPDATES = "updates"
    const val CHANNEL_DONE = "done"
    const val CHANNEL_MEDS = "meds"
    const val CHANNEL_ALARM = "alarm"
    /** "Novelo" with the phone locked (1.85): the listening one, quiet, and what the command has to say. */
    const val CHANNEL_WAKE = "wake"

    const val ID_MIC = 1001
    const val ID_DONE = 1002
    const val ID_UPDATE_AVAILABLE = 3001
    const val ID_UPDATED = 3002
    const val ID_UPDATE_DOWNLOAD = 3003
    const val ID_ALARM = 1003
    const val ID_WAKE = 1004
    const val ID_WAKE_BACK = 1005
    const val ID_WAKE_TOLD = 1006

    fun createChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannels(
            listOf(
                NotificationChannel(CHANNEL_REMIND, t(R.string.channel_remind), NotificationManager.IMPORTANCE_HIGH),
                NotificationChannel(CHANNEL_CHECKIN, t(R.string.channel_checkin), NotificationManager.IMPORTANCE_DEFAULT),
                NotificationChannel(CHANNEL_MIC, t(R.string.channel_mic), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) },
                NotificationChannel(CHANNEL_UPDATES, t(R.string.channel_updates), NotificationManager.IMPORTANCE_DEFAULT),
                NotificationChannel(CHANNEL_DONE, t(R.string.channel_done), NotificationManager.IMPORTANCE_DEFAULT),
                NotificationChannel(CHANNEL_MEDS, t(R.string.channel_meds), NotificationManager.IMPORTANCE_HIGH),
                NotificationChannel(CHANNEL_WAKE, t(R.string.channel_wake), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) },
                // The alarm makes its own sound and buzz (AlarmService): the channel only shows it, over everything.
                NotificationChannel(CHANNEL_ALARM, t(R.string.channel_alarm), NotificationManager.IMPORTANCE_HIGH).apply {
                    setSound(null, null)
                    enableVibration(false)
                    lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
                },
            ),
        )
    }
}
