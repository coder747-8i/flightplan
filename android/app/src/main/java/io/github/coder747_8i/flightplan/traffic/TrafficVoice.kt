package io.github.coder747_8i.flightplan.traffic

import android.content.Context
import android.media.AudioAttributes
import android.speech.tts.TextToSpeech
import java.util.Locale

/**
 * Spoken traffic callouts through whatever audio the phone uses (a Bluetooth headset or the
 * audio panel). A target is called when it becomes an advisory, and again if it's still one
 * 30 s later; proximate traffic inside the chosen range is called once.
 */
class TrafficVoice(ctx: Context) {
    private var ready = false
    private val tts = TextToSpeech(ctx.applicationContext) { status ->
        ready = status == TextToSpeech.SUCCESS
    }.apply {
        language = Locale.US
        setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
        )
        setSpeechRate(1.1f)
    }
    private val called = HashMap<Int, Pair<Threat, Long>>()

    fun update(placed: List<Placed>, proximateNm: Int, enabled: Boolean) {
        val now = System.currentTimeMillis()
        called.keys.retainAll(placed.map { it.t.address }.toSet())
        if (!enabled || !ready) return
        val alert = placed.filter { it.threat == Threat.ALERT }.minByOrNull { it.distNm }
        val prox = placed.filter {
            it.threat == Threat.PROXIMATE && it.distNm <= proximateNm && (it.relAltFt?.let { r -> kotlin.math.abs(r) <= 1000 } ?: false)
        }.minByOrNull { it.distNm }
        val p = alert ?: prox ?: return
        val last = called[p.t.address]
        val due = when {
            last == null -> true
            p.threat == Threat.ALERT && last.first != Threat.ALERT -> true
            p.threat == Threat.ALERT && now - last.second > 30_000 -> true
            else -> false
        }
        if (!due) return
        called[p.t.address] = p.threat to now
        tts.speak(TrafficLogic.callout(p), TextToSpeech.QUEUE_FLUSH, null, "traffic")
    }

    fun say(text: String) {
        if (ready) tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "say")
    }

    fun shutdown() = tts.shutdown()
}
