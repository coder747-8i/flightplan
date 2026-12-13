package io.github.coder747_8i.flightplan.stratux

import io.github.coder747_8i.flightplan.traffic.Target
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.SocketTimeoutException

/** What the Stratux has told us, as of [timeMs]. */
data class StratuxState(
    val connected: Boolean = false,
    val gpsValid: Boolean = false,
    val ownship: Gdl90.Report? = null,
    val ownshipMs: Long = 0,
    val geoAltFt: Int? = null,
    val traffic: List<Target> = emptyList(),
    val timeMs: Long = 0,
)

/**
 * Listens for GDL 90 on UDP 4000. Stratux sends it to every device that joined its Wi-Fi,
 * so there is nothing to set up: join the Stratux network and data starts arriving.
 */
class StratuxLink(private val scope: CoroutineScope, private val port: Int = 4000) {
    private val _state = MutableStateFlow(StratuxState())
    val state: StateFlow<StratuxState> = _state
    private var job: Job? = null

    private val traffic = HashMap<Int, Target>()
    @Volatile private var lastHeartbeat = 0L
    @Volatile private var gpsValid = false
    @Volatile private var own: Gdl90.Report? = null
    @Volatile private var ownMs = 0L
    @Volatile private var geoAlt: Int? = null

    fun start() {
        if (job != null) return
        job = scope.launch(Dispatchers.IO) { receive() }
        scope.launch {
            while (isActive) {
                publish()
                delay(250)
            }
        }
    }

    fun stop() {
        job?.cancel(); job = null
    }

    /** the Stratux's address, learned from its GDL90 packets */
    @Volatile var senderHost: String? = null
        private set

    private suspend fun receive() {
        while (scope.isActive) {
            try {
                DatagramSocket(null).use { sock ->
                    sock.reuseAddress = true
                    sock.broadcast = true
                    sock.soTimeout = 1000
                    sock.bind(InetSocketAddress(port))
                    val buf = ByteArray(4096)
                    val pkt = DatagramPacket(buf, buf.size)
                    while (scope.isActive) {
                        try {
                            sock.receive(pkt)
                            // the box sending GDL90 is the one to ask for ADS-B weather (StratuxWeather)
                            if (!pkt.address.isLoopbackAddress) senderHost = pkt.address.hostAddress
                            handle(buf, pkt.length)
                        } catch (_: SocketTimeoutException) {
                        }
                    }
                }
            } catch (e: Exception) {
                if (!scope.isActive) return
                delay(2000) // port busy or network changing: try again
            }
        }
    }

    /** Also used by the built-in simulator, which feeds the same bytes Stratux sends. */
    fun handle(buf: ByteArray, len: Int) {
        val now = System.currentTimeMillis()
        for (f in Gdl90.frames(buf, len)) {
            when (val m = Gdl90.decode(f)) {
                is Gdl90.Heartbeat -> { lastHeartbeat = now; gpsValid = m.gpsValid }
                is Gdl90.GeoAltitude -> geoAlt = m.feetHae
                is Gdl90.Report -> if (m.ownship) {
                    own = m; ownMs = now; lastHeartbeat = maxOf(lastHeartbeat, now - 500)
                } else synchronized(traffic) {
                    traffic[m.address] = Target(
                        m.address, m.callsign, m.lat, m.lon, m.altitudeFt, m.track, m.trackValid,
                        m.speedKt, m.verticalFpm, m.airborne, m.emitter, now,
                    )
                }
                null -> {}
            }
        }
    }

    private fun publish() {
        val now = System.currentTimeMillis()
        val ownAddr = own?.address
        val list = synchronized(traffic) {
            // Garmin drops a target 20 s after its last report
            traffic.values.removeAll { now - it.seenMs > 20_000 }
            traffic.values.filter { it.address != ownAddr || ownAddr == 0 }.toList()
        }
        _state.value = StratuxState(
            connected = now - lastHeartbeat < 5_000,
            gpsValid = gpsValid && now - ownMs < 5_000,
            ownship = own,
            ownshipMs = ownMs,
            geoAltFt = geoAlt,
            traffic = list,
            timeMs = now,
        )
    }
}
