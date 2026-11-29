package com.villamediana.novelo.wake

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.villamediana.novelo.NoveloActivity
import com.villamediana.novelo.NoveloApplication
import com.villamediana.novelo.Notifications
import com.villamediana.novelo.R
import com.villamediana.novelo.audio.MicService
import com.villamediana.novelo.mind.MindState
import com.villamediana.novelo.mind.Brain
import com.villamediana.novelo.data.Outcome
import com.villamediana.novelo.settings.t
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicLong

/** Her choice: the "Novelo" command on or off (kept where a receiver can read it at boot, without waiting). */
object WakePrefs {
    private const val ON = "on"
    private fun prefs(context: Context): SharedPreferences = context.getSharedPreferences("wake", Context.MODE_PRIVATE)
    private val _on = MutableStateFlow<Boolean?>(null)

    fun on(context: Context): Boolean = prefs(context).getBoolean(ON, false)

    fun flow(context: Context): StateFlow<Boolean?> = _on.also { if (it.value == null) it.value = on(context) }

    fun set(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(ON, on).apply()
        _on.value = on
        WakeService.sync(context)
    }
}

/**
 * "Novelo" with the phone locked (1.85): a foreground service that keeps the microphone and listens for the
 * word on the phone itself ([WakeListener]: nothing leaves the phone until it is heard; a quiet room costs
 * nearly nothing). Heard, the phone buzzes once and [LiveCall] opens the conversation with GPT-Live through
 * the Novelo's server; it ends by itself and the phone buzzes twice. What was asked goes through the Mind
 * like anything said, so it is there when she opens the app.
 *
 * Android lets a microphone service start only while the app is on screen: it starts from the app (and
 * from Ajustes); after the phone restarts, a notification asks for one tap to bring it back.
 */
class WakeService : Service() {
    @Volatile private var running = false
    private var thread: Thread? = null
    private var listener: WakeOnnx? = null
    @Volatile private var call: LiveCall? = null
    private var player: CallPlayer? = null
    /** Where the microphone listens from: the word's plain microphone, or, during a call out loud, the call's (echo cancelled). */
    @Volatile private var micSource = MediaRecorder.AudioSource.VOICE_RECOGNITION
    /** The call is in communication mode (out loud, the echo canceller on): undone when it ends. */
    private var callMode = false
    private var focus: AudioFocusRequest? = null
    private var wake: PowerManager.WakeLock? = null
    private val ring = ArrayDeque<ShortArray>()
    private var lastWake = 0L
    private var above = 0
    private var fired = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PAUSE -> {
                WakePrefs.set(this, false)
                return START_NOT_STICKY
            }
            ACTION_HANG_UP -> {
                call?.hangUp()
                return START_NOT_STICKY
            }
        }
        if (!foreground()) {
            // Android didn't let the microphone start (from the background): one tap on the app brings it back.
            stopSelf()
            if (WakePrefs.on(this)) askToComeBack(this)
            return START_NOT_STICKY
        }
        if (!running) start()
        return if (WakePrefs.on(this)) START_STICKY else START_NOT_STICKY
    }

    private fun foreground(): Boolean {
        Notifications.createChannels(this)
        val open = PendingIntent.getActivity(this, 0, Intent(this, NoveloActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        val b = NotificationCompat.Builder(this, Notifications.CHANNEL_WAKE)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(ContextCompat.getColor(this, R.color.accent))
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
        if (call != null) {
            val end = PendingIntent.getService(this, 3, Intent(this, WakeService::class.java).setAction(ACTION_HANG_UP), PendingIntent.FLAG_IMMUTABLE)
            b.setContentTitle(t(R.string.wake_talking)).addAction(0, t(R.string.wake_hang_up), end).setPriority(NotificationCompat.PRIORITY_DEFAULT)
        } else {
            val pause = PendingIntent.getService(this, 2, Intent(this, WakeService::class.java).setAction(ACTION_PAUSE), PendingIntent.FLAG_IMMUTABLE)
            b.setContentTitle(t(R.string.wake_listening)).addAction(0, t(R.string.wake_turn_off), pause).setPriority(NotificationCompat.PRIORITY_MIN)
        }
        return runCatching { ServiceCompat.startForeground(this, Notifications.ID_WAKE, b.build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) }.isSuccess
    }

    private fun start() {
        running = true
        thread = Thread({ loop() }, "novelo-wake").apply { priority = Thread.MAX_PRIORITY - 1; start() }
    }

    /** The microphone, 80 ms at a time: to the listener, and to the call while there is one. */
    @SuppressLint("MissingPermission")
    private fun loop() {
        listener = runCatching { WakeOnnx(assets.open(MODEL).use { it.readBytes() }) }.getOrNull()
        val chunk = ShortArray(CHUNK)
        while (running) {
            // The app's own recording, a phone call: the microphone is theirs; this waits.
            if (MicService.recording || inCall()) {
                Thread.sleep(500)
                continue
            }
            val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val source = micSource
            val record = runCatching {
                AudioRecord(source, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, RATE * 2 * 2))
            }.getOrNull()
            if (record == null || record.state != AudioRecord.STATE_INITIALIZED) {
                record?.release()
                // The call's microphone didn't open: the plain one (the call then sends silence while it talks).
                if (source != MediaRecorder.AudioSource.VOICE_RECOGNITION) {
                    micSource = MediaRecorder.AudioSource.VOICE_RECOGNITION
                    player?.echoCancelled = false
                } else Thread.sleep(2_000)
                continue
            }
            // The call's microphone takes its voice out (most phones do it by themselves in this mode; the effect, where
            // there is one, makes sure).
            val aec = if (source == MediaRecorder.AudioSource.VOICE_COMMUNICATION && AcousticEchoCanceler.isAvailable()) {
                runCatching { AcousticEchoCanceler.create(record.audioSessionId)?.apply { enabled = true } }.getOrNull()
            } else null
            try {
                record.startRecording()
                // A call beginning or ending changes the microphone: this one closes and the other opens (~0.1 s).
                while (running && micSource == source && !(MicService.recording && call == null) && !inCall()) {
                    var got = 0
                    while (got < CHUNK && running) {
                        val n = record.read(chunk, got, CHUNK - got)
                        if (n <= 0) break
                        got += n
                    }
                    if (got < CHUNK) break
                    val c = chunk.copyOf()
                    hear(c)
                }
            } catch (_: Throwable) {
            } finally {
                runCatching { record.stop() }
                runCatching { aec?.release() }
                record.release()
            }
        }
    }

    private fun hear(c: ShortArray) {
        ring.addLast(c)
        while (ring.size > RING) ring.removeFirst()
        val now = System.currentTimeMillis()
        val score = runCatching { listener?.feed(c) ?: 0f }.getOrDefault(0f)
        // Over the line for [PATIENCE] blocks in a row: "Novelo" — the conversation opens at once.
        var fire = false
        if (score >= THRESHOLD) {
            above++
            if (!fired && above >= PATIENCE && now - lastWake > REFRACTORY_MS) fire = true
        } else {
            above = 0
            fired = false
        }
        if (fire) {
            fired = true
            lastWake = now
        }
        val current = call
        if (current != null) {
            current.mic(c)
            if (fire) current.wake()
            return
        }
        if (fire) begin(ring.toList().takeLast(PREROLL))
    }

    /** "Novelo" heard: a buzz, its "Oi" (so she knows it listens, even with the phone away), and the conversation opens. */
    private fun begin(preroll: List<ShortArray>) {
        if (call != null) return
        val graph = NoveloApplication.graph
        if (!graph.server.available) return
        holdWake()
        // Out loud (no earphones) it is a phone call on the speaker for Android: its echo canceller lets her talk over it.
        val out = !CallPlayer.headsetOn(this) && startCallMode()
        val p = CallPlayer(this, communication = out).also { player = it }
        takeFocus(p.attrs)
        val lang = com.villamediana.novelo.settings.Lang.current
        val langName = VoicePrompt.name(lang)
        val words = LiveWords(
            VoicePrompt.instructions(lang), t(R.string.live_greet), VoiceData.note(langName, t(R.string.live_not_heard)), VoiceData.note(langName, t(R.string.live_still_going)),
            greetAudio = greeting(lang.key),
        )
        val c = LiveCall(
            scope = graph.scope,
            dialer = LiveSocket(graph.http, graph.server, graph.scope),
            words = words,
            sound = p,
            ask = { said -> voiceData(said, graph.mind.spoken(said)) },
            ended = { end -> ended(end) },
            confirmed = { buzz(longArrayOf(0, 45), intArrayOf(0, 200)) },
        )
        call = c
        foreground()
        c.start(preroll)
    }

    private fun ended(end: LiveCall.End) {
        // The phone's audio back as it was before the call is let go (else the word's microphone would take it for a phone call).
        endCallMode()
        call = null
        player = null
        dropFocus()
        releaseWake()
        if (end.code == null) buzz(longArrayOf(0, 30, 90, 30), intArrayOf(0, 120, 0, 120))
        else {
            buzz(longArrayOf(0, 260), intArrayOf(0, 255))
            tell(this, when (end.code) {
                "plan" -> t(R.string.need_novelo_ended)
                "quota", "rate_limited" -> t(R.string.novelo_quota)
                "offline" -> t(R.string.wake_offline)
                else -> t(R.string.wake_failed)
            })
        }
        foreground()
    }

    /** Its "Oi" in the app's language (GPT-Live's own voice, recorded once: assets/wake/oi-<lang>.pcm, 16 kHz). */
    private fun greeting(lang: String): ShortArray? = runCatching {
        val b = assets.open("wake/oi-$lang.pcm").use { it.readBytes() }
        ShortArray(b.size / 2).also { java.nio.ByteBuffer.wrap(b).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(it) }
    }.getOrNull()

    /**
     * What the Mind did, as data for GPT-Live to tell in its own words ([VoiceData]): its answer, what it changed,
     * and the items and medicines that answer — what the screen shows as cards under the answer.
     */
    private suspend fun voiceData(said: String, s: MindState?): String = when (s) {
        is MindState.Answer -> {
            val db = NoveloApplication.graph.db
            val zone = java.time.ZoneId.systemDefault()
            val now = System.currentTimeMillis()
            val done = s.outcomes.map { o ->
                VoiceData.Done(o.action, if (o.action == Outcome.DELETED) null else db.entries().get(o.entryId)?.let { Brain.line(it, zone, now) })
            }
            val doneIds = s.outcomes.mapTo(HashSet()) { it.entryId }
            val shownIds = s.shown.filter { it !in doneIds }
            val byId = db.entries().getAll(shownIds).associateBy { it.id }
            val items = shownIds.mapNotNull(byId::get).map { Brain.line(it, zone, now, long = true, bodyMax = 160) } +
                listOfNotNull(s.photos.size.takeIf { it > 0 }?.let { "$it foto(s) que respondem: estão no app" })
            val medIds = (s.shownMeds + s.meds).distinct()
            val meds = if (medIds.isEmpty()) emptyList() else {
                val taken = db.meds().allTaken()
                medIds.mapNotNull { db.meds().get(it) }.map { Brain.medLine(it, taken, zone, now) }
            }
            VoiceData.of(langName(), s.said.ifBlank { said }, Speak.of(s.reply), done, items, meds)
        }
        is MindState.Problem -> VoiceData.failed(langName(), said, s.message)
        else -> VoiceData.note(langName(), t(R.string.live_still_going))
    }

    private fun langName(): String = VoicePrompt.name(com.villamediana.novelo.settings.Lang.current)

    /**
     * The call out loud in communication mode, like a call on the speaker: the microphone switches to the call's
     * (VOICE_COMMUNICATION, the phone's echo canceller on) and its voice goes to the speaker (the phone is away).
     * False when Android didn't take it: the call goes as up to 1.85.4 (silence while it talks).
     */
    private fun startCallMode(): Boolean {
        val am = getSystemService(AudioManager::class.java) ?: return false
        runCatching { am.mode = AudioManager.MODE_IN_COMMUNICATION }
        if (runCatching { am.mode }.getOrNull() != AudioManager.MODE_IN_COMMUNICATION) {
            runCatching { am.mode = AudioManager.MODE_NORMAL }
            return false
        }
        // On the speaker for sure: in this mode the sound would go to the ear's speaker, unheard with the phone away.
        val speaker = if (Build.VERSION.SDK_INT >= 31) {
            runCatching {
                am.availableCommunicationDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }?.let { am.setCommunicationDevice(it) } == true
            }.getOrDefault(false)
        } else {
            @Suppress("DEPRECATION")
            runCatching { am.isSpeakerphoneOn = true; am.isSpeakerphoneOn }.getOrDefault(false)
        }
        if (!speaker) {
            runCatching { am.mode = AudioManager.MODE_NORMAL }
            return false
        }
        callMode = true
        micSource = MediaRecorder.AudioSource.VOICE_COMMUNICATION
        return true
    }

    private fun endCallMode() {
        micSource = MediaRecorder.AudioSource.VOICE_RECOGNITION
        if (!callMode) return
        callMode = false
        val am = getSystemService(AudioManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 31) runCatching { am.clearCommunicationDevice() }
        else {
            @Suppress("DEPRECATION")
            runCatching { am.isSpeakerphoneOn = false }
        }
        runCatching { am.mode = AudioManager.MODE_NORMAL }
    }

    private fun inCall(): Boolean = runCatching {
        val m = getSystemService(AudioManager::class.java).mode
        m == AudioManager.MODE_IN_CALL || m == AudioManager.MODE_IN_COMMUNICATION || m == AudioManager.MODE_RINGTONE
    }.getOrDefault(false) && call == null

    private fun takeFocus(attrs: AudioAttributes) {
        val am = getSystemService(AudioManager::class.java) ?: return
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(attrs)
            .setOnAudioFocusChangeListener { }
            .build()
        runCatching { am.requestAudioFocus(req) }
        focus = req
    }

    private fun dropFocus() {
        val am = getSystemService(AudioManager::class.java) ?: return
        focus?.let { runCatching { am.abandonAudioFocusRequest(it) } }
        focus = null
    }

    /** The CPU awake while the conversation goes (the screen may be off); three minutes at most. */
    private fun holdWake() {
        if (wake?.isHeld == true) return
        wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "novelo:call").apply {
            setReferenceCounted(false)
            acquire(3 * 60_000L)
        }
    }

    private fun releaseWake() {
        wake?.takeIf { it.isHeld }?.release()
        wake = null
    }

    private fun buzz(timings: LongArray, strengths: IntArray) {
        val v = if (Build.VERSION.SDK_INT >= 31) getSystemService(VibratorManager::class.java)?.defaultVibrator
        else @Suppress("DEPRECATION") getSystemService(Vibrator::class.java)
        runCatching { v?.takeIf { it.hasVibrator() }?.vibrate(VibrationEffect.createWaveform(timings, strengths, -1)) }
    }

    private fun stop() {
        running = false
        call?.hangUp()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        running = false
        call?.hangUp()
        endCallMode()
        dropFocus()
        releaseWake()
        thread?.join(500)
        if (instance === this) instance = null
        super.onDestroy()
    }

    /** Android 15 caps how long some foreground services run in the background; this one only listens. */
    override fun onTimeout(startId: Int, fgsType: Int) = stop()

    companion object {
        const val RATE = 16000
        const val CHUNK = 1280
        /** Last ~2 s of microphone kept: the word and what she says right after it go to the call. */
        const val RING = 25
        const val PREROLL = 14
        /** The wake word model (tools/wake: livekit-wakeword fine-tuned on "Novelo"). */
        const val MODEL = "wake/novelo.onnx"
        /**
         * The detector's line, for so many 80 ms blocks in a row (tools/wake/RESULT.md, 1.85.2): 96% of natural
         * voices' "Novelo" heard even low under talk, ~98% said to the phone in a quiet room; about one false wake
         * in four hours of nonstop talk and noise (it opens a call that closes by itself in ~6 s).
         */
        const val THRESHOLD = 0.6f
        const val PATIENCE = 2
        const val REFRACTORY_MS = 2_000L
        private const val ACTION_PAUSE = "com.villamediana.novelo.wake.PAUSE"
        private const val ACTION_HANG_UP = "com.villamediana.novelo.wake.HANG_UP"

        @Volatile var instance: WakeService? = null

        /** A call going on now. */
        val talking: Boolean get() = instance?.call != null

        private fun allowed(context: Context): Boolean =
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED &&
                NoveloApplication.graph.server.available

        /** In step with her choice: on (and allowed) → listening; off → gone. From the app, which is on screen. */
        fun sync(context: Context) {
            val on = WakePrefs.on(context) && allowed(context)
            if (on) {
                runCatching { ContextCompat.startForegroundService(context, Intent(context, WakeService::class.java)) }
                context.getSystemService(NotificationManager::class.java)?.cancel(Notifications.ID_WAKE_BACK)
            } else if (instance != null && instance?.call == null) {
                instance?.stop()
            }
        }

        /** After a restart (or Android stopping it): a quiet notification; one tap opens the app and it listens again. */
        fun askToComeBack(context: Context) {
            Notifications.createChannels(context)
            val open = PendingIntent.getActivity(context, 4, Intent(context, NoveloActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
            val n = NotificationCompat.Builder(context, Notifications.CHANNEL_WAKE)
                .setSmallIcon(R.drawable.ic_notification)
                .setColor(ContextCompat.getColor(context, R.color.accent))
                .setContentTitle(t(R.string.wake_come_back))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            runCatching { context.getSystemService(NotificationManager::class.java)?.notify(Notifications.ID_WAKE_BACK, n) }
        }

        private fun tell(context: Context, text: String) {
            val open = PendingIntent.getActivity(context, 5, Intent(context, NoveloActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
            val n = NotificationCompat.Builder(context, Notifications.CHANNEL_WAKE)
                .setSmallIcon(R.drawable.ic_notification)
                .setColor(ContextCompat.getColor(context, R.color.accent))
                .setContentTitle(t(R.string.wake_title))
                .setContentText(text)
                .setContentIntent(open)
                .setAutoCancel(true)
                .setTimeoutAfter(60_000)
                .build()
            runCatching { context.getSystemService(NotificationManager::class.java)?.notify(Notifications.ID_WAKE_TOLD, n) }
        }
    }
}

/**
 * Its voice out of the phone (or the earphones): 16 kHz mono, written by a thread of its own. [communication]: out
 * loud in the call's mode — played as a call's voice, which is what the phone's echo canceller takes out of the microphone.
 */
class CallPlayer(private val context: Context, communication: Boolean = false) : CallSound {
    private val queue = LinkedBlockingQueue<ShortArray>()
    private val written = AtomicLong(0)
    @Volatile private var open = true
    val attrs: AudioAttributes = if (communication) CALL_ATTRS else ATTRS
    @Volatile override var echoCancelled: Boolean = communication
    private val track: AudioTrack = AudioTrack.Builder()
        .setAudioAttributes(attrs)
        .setAudioFormat(AudioFormat.Builder().setSampleRate(16000).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
        .setTransferMode(AudioTrack.MODE_STREAM)
        .setBufferSizeInBytes(maxOf(AudioTrack.getMinBufferSize(16000, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT), 16000))
        .build()

    init {
        // It sounds once 0.2 s is in, not the whole 0.5 s buffer: it answers sooner, and when she talks over it and
        // GPT-Live stops, little of what it was saying is still left to play (the buffer still takes the network's bumps).
        if (Build.VERSION.SDK_INT >= 31) runCatching { track.setStartThresholdInFrames(START_FRAMES) }
    }
    private val writer = Thread({
        track.play()
        while (open) {
            val pcm = runCatching { queue.poll(200, java.util.concurrent.TimeUnit.MILLISECONDS) }.getOrNull() ?: continue
            track.write(pcm, 0, pcm.size)
            written.addAndGet(pcm.size.toLong())
        }
    }, "novelo-voice").apply { start() }

    override fun play(pcm: ShortArray) { if (open) queue.offer(pcm) }

    override fun drained(): Boolean = queue.isEmpty() && runCatching { track.playbackHeadPosition.toLong() and 0xffffffffL }.getOrDefault(0L) >= written.get() - 160

    override fun stop() {
        open = false
        writer.join(500)
        runCatching { track.stop() }
        track.release()
    }

    override val headset: Boolean
        get() = headsetOn(context)

    companion object {
        val ATTRS: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        /** 0.2 s at 16 kHz. */
        const val START_FRAMES = 3_200
        /** Out loud in the call's mode: a call's voice (the echo canceller's reference). */
        val CALL_ATTRS: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()

        /** Earphones (wired, Bluetooth, USB) on: its voice doesn't come back into the microphone. */
        fun headsetOn(context: Context): Boolean = runCatching {
            context.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
                it.type in setOf(
                    AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                    AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_BLE_HEADSET,
                )
            }
        }.getOrDefault(false)
    }
}

/** An answer made for the screen, said out loud: no list marks, no bold, one sentence after the other. */
object Speak {
    fun of(reply: String): String = reply
        .replace("**", "")
        .lines()
        .map { it.trim().removePrefix("- ").removePrefix("• ").removePrefix("* ").trim() }
        .filter { it.isNotEmpty() }
        .joinToString(" ") { if (it.last() in ".!?:;") it else "$it." }
        .take(1_800)
}
