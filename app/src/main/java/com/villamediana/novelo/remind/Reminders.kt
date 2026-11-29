package com.villamediana.novelo.remind

import com.villamediana.novelo.settings.t
import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.villamediana.novelo.NoveloApplication
import com.villamediana.novelo.NoveloActivity
import com.villamediana.novelo.Notifications
import com.villamediana.novelo.R
import com.villamediana.novelo.data.Entry
import com.villamediana.novelo.data.NoveloDatabase
import com.villamediana.novelo.data.Kind
import com.villamediana.novelo.data.Progress
import com.villamediana.novelo.data.Status
import com.villamediana.novelo.mind.ReminderSync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/**
 * Reminders and check-ins on AlarmManager: one alarm per entry and kind, exact when Android allows
 * it (USE_EXACT_ALARM), re-armed after a reboot or an update.
 */
class Reminders(private val context: Context, private val db: NoveloDatabase) : ReminderSync {
    private val alarms = context.getSystemService(AlarmManager::class.java)

    /** The medicines' reminders (one alarm, on the next time). */
    val meds = MedAlarms(context, db)

    override suspend fun syncMeds() = meds.sync()

    override suspend fun medTaken(at: Long) = meds.dismissIfDone(at)

    override suspend fun sync(entryIds: List<Long>) {
        entryIds.forEach { id ->
            val e = db.entries().get(id)
            // One that already rang keeps its time (it isn't done) but doesn't ring again.
            arm(id, REMIND, e?.remindAt?.takeIf { it > System.currentTimeMillis() && it != e.rungAt })
            arm(id, CHECK_IN, e?.checkInAt?.takeIf { it > System.currentTimeMillis() && e.isOpenTask })
            // Done in the app (or gone): its notification, if it is up, goes too — one that repeats, when the time that rang is done (or let go).
            val notifications = NotificationManagerCompat.from(context)
            if (e == null || (e.kindEnum == Kind.TASK && e.statusEnum == Status.DONE)) {
                notifications.cancel(notificationId(id, REMIND))
                notifications.cancel(notificationId(id, CHECK_IN))
                AlarmService.stopFor(context, id)
            } else if (Repeat.repeats(e) && e.rungAt != null && e.rungAt in Repeat.behind(e)) {
                notifications.cancel(notificationId(id, REMIND))
            }
        }
    }

    /**
     * Every reminder and check-in again (boot, update, app opening). One whose time passed while
     * the phone was off is armed too: AlarmManager fires it right away, late but not lost.
     */
    suspend fun syncAll() {
        db.entries().withReminder().forEach { arm(it.id, REMIND, it.remindAt?.takeIf { at -> at != it.rungAt }) }
        db.entries().withCheckIn().forEach { arm(it.id, CHECK_IN, it.checkInAt) }
        meds.sync()
    }

    @SuppressLint("MissingPermission") // USE_EXACT_ALARM (33+) / SCHEDULE_EXACT_ALARM (≤32), checked below
    private fun arm(entryId: Long, kind: Int, at: Long?) {
        val pi = pending(entryId, kind, at ?: 0L, create = at != null) ?: return
        if (at == null) {
            alarms.cancel(pi)
            pi.cancel()
            return
        }
        val exact = Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()
        if (exact) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
    }

    /** What a reminder says: its title, and a line (its text — never a sensitive one's —, or when it is due). */
    fun words(e: Entry, kind: Int, at: Long): Pair<String, String> {
        val checkIn = kind == CHECK_IN
        val said = when {
            checkIn -> e.title
            e.sensitive -> t(R.string.notif_sensitive)
            e.body.isNotBlank() -> e.body.take(160)
            e.dueAt != null && !Repeat.repeats(e) -> DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(e.dueAt))
            else -> ""
        }
        // One that repeats says which of its times this is ("20:00 · Oferecer alimentação…").
        val text = if (!checkIn && Repeat.repeats(e) && at > 0) listOf(com.villamediana.novelo.ui.components.Dates.time(at), said).filter { it.isNotBlank() }.joinToString(" · ") else said
        return (if (checkIn) t(R.string.notif_checkin_title) else e.title) to text
    }

    /**
     * Its time came: as an alarm, when it rings as one (a reminder with [Entry.alarm] on), else — or when
     * Android won't let it ring, or it is long late (the phone was off) — the notification.
     */
    fun alert(e: Entry, kind: Int, at: Long) {
        if (kind == REMIND && e.alarm && System.currentTimeMillis() - at < LATE_MS) {
            val (title, text) = words(e, kind, at)
            if (AlarmService.ring(context, Ringing(title, text, at, entryId = e.id, task = e.kindEnum == Kind.TASK))) return
        }
        show(e, kind, at)
    }

    /** The notification of a reminder or check-in ([silent]: it already rang as an alarm). */
    @SuppressLint("MissingPermission")
    fun show(e: Entry, kind: Int, at: Long, silent: Boolean = false) {
        val allowed = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (!allowed) return
        Notifications.createChannels(context)
        val id = notificationId(e.id, kind)
        val open = PendingIntent.getActivity(
            context, id,
            NoveloActivity.openEntry(context, e.id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val checkIn = kind == CHECK_IN
        val (title, text) = words(e, kind, at)
        val b = NotificationCompat.Builder(context, if (checkIn) Notifications.CHANNEL_CHECKIN else Notifications.CHANNEL_REMIND)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(ContextCompat.getColor(context, R.color.accent))
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setSilent(silent)
            .setCategory(if (checkIn) NotificationCompat.CATEGORY_REMINDER else NotificationCompat.CATEGORY_ALARM)
            .setPriority(if (checkIn) NotificationCompat.PRIORITY_DEFAULT else NotificationCompat.PRIORITY_HIGH)
        if (checkIn) {
            val talk = PendingIntent.getActivity(
                context, id + 1,
                NoveloActivity.talkAbout(context, e.id),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            b.addAction(0, t(R.string.notif_talk), talk)
        }
        if (e.kindEnum == Kind.TASK) b.addAction(0, t(R.string.notif_done), action(ACTION_DONE, e.id, kind, at))
        b.addAction(0, t(R.string.notif_snooze), action(ACTION_SNOOZE, e.id, kind, at))
        NotificationManagerCompat.from(context).notify(id, b.build())
    }

    private fun action(action: String, entryId: Long, kind: Int, at: Long): PendingIntent {
        val intent = Intent(context, ReminderReceiver::class.java).setAction(action)
            .putExtra(EXTRA_ENTRY, entryId)
            .putExtra(EXTRA_KIND, kind)
            .putExtra(EXTRA_AT, at)
        val code = requestCode(entryId, kind) * 4 + (if (action == ACTION_DONE) 1 else 2)
        return PendingIntent.getBroadcast(context, code, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    /** Done from the notification or the alarm: the same as ticking it in the app — one that repeats, the time that rang (put off: the one that counts now). */
    suspend fun done(entryId: Long, kind: Int, at: Long) {
        val e = db.entries().get(entryId) ?: return
        val library = NoveloApplication.graph.library
        if (Repeat.repeats(e)) {
            val zone = java.time.ZoneId.systemDefault()
            val time = at.takeIf { it != 0L && Repeat.isTime(e, it, zone) } ?: Repeat.current(e, System.currentTimeMillis(), zone)
            if (time != null) library.setTime(e.id, time, done = true)
        } else library.setStatus(e.id, Status.DONE)
        NotificationManagerCompat.from(context).cancel(notificationId(e.id, kind))
    }

    /** Again in [ms] — one that repeats rings at its next time if that comes first. */
    suspend fun snooze(entryId: Long, kind: Int, ms: Long) {
        val e = db.entries().get(entryId) ?: return
        val later = System.currentTimeMillis() + ms
        val at = if (kind == REMIND) minOf(later, Repeat.nextRing(e, System.currentTimeMillis(), java.time.ZoneId.systemDefault()) ?: later) else later
        db.entries().update(if (kind == CHECK_IN) e.copy(checkInAt = at) else e.copy(remindAt = at))
        sync(listOf(e.id))
        NotificationManagerCompat.from(context).cancel(notificationId(e.id, kind))
    }

    private fun pending(entryId: Long, kind: Int, at: Long, create: Boolean): PendingIntent? {
        val intent = Intent(context, ReminderReceiver::class.java)
            .setAction(ACTION_FIRE)
            .putExtra(EXTRA_ENTRY, entryId)
            .putExtra(EXTRA_KIND, kind)
            .putExtra(EXTRA_AT, at)
        val flags = PendingIntent.FLAG_IMMUTABLE or (if (create) PendingIntent.FLAG_UPDATE_CURRENT else PendingIntent.FLAG_NO_CREATE)
        return PendingIntent.getBroadcast(context, requestCode(entryId, kind), intent, flags)
    }

    companion object {
        const val REMIND = 0
        const val CHECK_IN = 1

        /** Later than this (the phone was off at its time), an alarm comes only as a notification. */
        const val LATE_MS = 10 * 60_000L
        const val ACTION_FIRE = "com.villamediana.novelo.remind.FIRE"
        const val ACTION_DONE = "com.villamediana.novelo.remind.DONE"
        const val ACTION_SNOOZE = "com.villamediana.novelo.remind.SNOOZE"
        const val EXTRA_ENTRY = "entry"
        const val EXTRA_KIND = "kind"
        const val EXTRA_AT = "at"

        /**
         * The alarm's number for an entry. The ids made on a computer (Novelo Web) are far above an
         * Int: those are folded into a range of their own; the phone's own keep the number they always had.
         */
        fun requestCode(entryId: Long, kind: Int): Int =
            if (entryId in 0 until (1L shl 29)) (entryId * 2 + kind).toInt()
            else (1 shl 30) + (((entryId xor (entryId ushr 31)) and 0x0FFFFFFFL).toInt() * 2 + kind) % (1 shl 29)
        fun notificationId(entryId: Long, kind: Int): Int = 10_000 + requestCode(entryId, kind)
    }
}

/** An alarm went off, or a notification button was tapped. */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val entryId = intent.getLongExtra(Reminders.EXTRA_ENTRY, -1)
        if (entryId < 0) return
        val kind = intent.getIntExtra(Reminders.EXTRA_KIND, Reminders.REMIND)
        val graph = NoveloApplication.graph
        val result = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val db = graph.db
                val e = db.entries().get(entryId) ?: return@launch
                when (intent.action) {
                    Reminders.ACTION_FIRE -> fire(db, e, kind, intent.getLongExtra(Reminders.EXTRA_AT, 0))
                    Reminders.ACTION_DONE -> graph.reminders.done(e.id, kind, intent.getLongExtra(Reminders.EXTRA_AT, 0L))
                    // An hour later.
                    Reminders.ACTION_SNOOZE -> graph.reminders.snooze(e.id, kind, 60 * 60_000L)
                }
            } finally {
                result.finish()
            }
        }
    }

    private suspend fun fire(db: NoveloDatabase, e: Entry, kind: Int, at: Long) {
        // Moved or cleared since it was armed: this one is stale.
        val current = if (kind == Reminders.CHECK_IN) e.checkInAt else e.remindAt
        if (current == null || (at != 0L && current != at)) return
        if (kind == Reminders.CHECK_IN && !e.isOpenTask) return
        if (kind == Reminders.CHECK_IN) db.entries().update(e.copy(checkInAt = null)) // asked once; the answer may set the next
        else if (Repeat.read(e.repeat) != null) {
            // One that repeats rings next at its next time not done. The time that rang stays to be ticked (Hoje,
            // then Atrasadas): rung isn't done (1.70 — before, it left Hoje for the next one).
            val next = Repeat.nextRing(e, maxOf(current, System.currentTimeMillis()), java.time.ZoneId.systemDefault())
            db.entries().update(e.copy(remindAt = next, rungAt = current))
            if (next != null) NoveloApplication.graph.reminders.sync(listOf(e.id))
        } else {
            // Any other keeps its time (the task stays in Hoje, late when not done) and doesn't ring again.
            db.entries().update(e.copy(rungAt = current))
        }
        NoveloApplication.graph.reminders.alert(e, kind, current)
    }
}

/** After a reboot or an update — or when the clock or the time zone changes (a medicine's 08:00 is the new 08:00) — the alarms are armed again. */
class RearmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED &&
            intent.action != "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED" &&
            intent.action != Intent.ACTION_TIMEZONE_CHANGED && intent.action != Intent.ACTION_TIME_CHANGED
        ) return
        // The "Novelo" command can't start its microphone from here (Android): one tap on a notification brings it back.
        if ((intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) &&
            com.villamediana.novelo.wake.WakePrefs.on(context) && com.villamediana.novelo.wake.WakeService.instance == null
        ) {
            com.villamediana.novelo.wake.WakeService.askToComeBack(context)
        }
        val result = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                NoveloApplication.graph.reminders.syncAll()
            } finally {
                result.finish()
            }
        }
    }
}
