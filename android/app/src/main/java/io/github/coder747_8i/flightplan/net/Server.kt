package io.github.coder747_8i.flightplan.net

import android.content.Context
import io.github.coder747_8i.flightplan.data.Plan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.buildJsonObject
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

class SignInRequired : IOException("Sign in to your Flightplan server")
class ServerError(msg: String) : IOException(msg)

/**
 * The Flightplan server: sign-in with the account password (the same session cookie the web
 * app gets, kept on the phone), and the API calls the app makes. The same OkHttp client
 * loads the chart tiles for MapLibre, so tiles carry the session too.
 */
class Server(private val ctx: Context) {
    private val prefs = ctx.getSharedPreferences("server", Context.MODE_PRIVATE)
    val json = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }

    /** "https://flightplan.example.com" with no trailing slash, or "" before setup. */
    var origin: String
        get() = prefs.getString("origin", "") ?: ""
        set(v) = prefs.edit().putString("origin", normalize(v)).apply()

    private val jar = object : CookieJar {
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            cookies.firstOrNull { it.name == COOKIE }?.let { c ->
                if (c.value.isEmpty() || c.expiresAt < System.currentTimeMillis()) prefs.edit().remove("session").apply()
                else prefs.edit().putString("session", c.value).putString("sessionHost", url.host).apply()
            }
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            val v = prefs.getString("session", null) ?: return emptyList()
            // only ever send it to the server it came from
            if (url.host != prefs.getString("sessionHost", null)) return emptyList()
            return listOf(Cookie.Builder().name(COOKIE).value(v).hostOnlyDomain(url.host).path("/").build())
        }
    }

    val http: OkHttpClient = OkHttpClient.Builder()
        .cookieJar(jar)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            val r = chain.request()
            val b = r.newBuilder().header("User-Agent", "Flightplan-Android")
            // the server refuses changes without this header (lib.rs `guard`)
            if (r.method != "GET" && r.method != "HEAD") b.header("X-Flightplan", "1")
            chain.proceed(b.build())
        }
        .build()

    val signedIn get() = prefs.getString("session", null) != null && origin.isNotEmpty()

    fun forgetSession() = prefs.edit().remove("session").apply()

    private fun url(path: String) = (origin + path).toHttpUrlOrNull() ?: throw ServerError("The server address isn't valid")

    private fun check(r: Response): String {
        val body = r.body?.string().orEmpty()
        if (r.code == 401) throw SignInRequired()
        if (!r.isSuccessful) {
            val msg = runCatching { json.parseToJsonElement(body).jsonObject["error"]?.jsonPrimitive?.content }.getOrNull()
            throw ServerError(msg ?: "The server answered ${r.code}")
        }
        return body
    }

    suspend fun get(path: String): String = withContext(Dispatchers.IO) {
        http.newCall(Request.Builder().url(url(path)).build()).execute().use(::check)
    }

    suspend fun postRaw(path: String, body: JsonObject): String = post(path, body)

    private suspend fun post(path: String, body: JsonObject): String = withContext(Dispatchers.IO) {
        val rb = body.toString().toRequestBody("application/json".toMediaType())
        http.newCall(Request.Builder().url(url(path)).post(rb).build()).execute().use(::check)
    }

    /** Who the server greets ("Alex") and whether it wants a name too (several people). */
    data class Status(val name: String, val multi: Boolean, val configured: Boolean, val signedIn: Boolean)

    suspend fun status(): Status {
        val o = json.parseToJsonElement(get("/api/auth/status")).jsonObject
        fun b(k: String) = o[k]?.jsonPrimitive?.boolean ?: false
        return Status(o["name"]?.jsonPrimitive?.content.orEmpty(), b("multi"), b("configured"), b("signedIn"))
    }

    suspend fun signIn(name: String, password: String) {
        post("/api/auth/login", buildJsonObject { put("name", name); put("password", password) })
        if (prefs.getString("session", null) == null) throw ServerError("The server didn't start a session")
    }

    suspend fun signOut() {
        runCatching { post("/api/auth/logout", buildJsonObject {}) }
        forgetSession()
    }

    suspend fun plans(): List<Plan> = json.decodeFromString(get("/api/plans"))

    /** The raw airport list (see Store.saveAirports). */
    suspend fun airportsRaw(): String = get("/api/mobile/airports")

    /** Terrain, obstacles and airspace along a path ([lat, lon] points), raw JSON for caching. */
    suspend fun profileRaw(path: List<Pair<Double, Double>>, stepNm: Double): String = post("/api/profile", buildJsonObject {
        put("path", kotlinx.serialization.json.JsonArray(path.map { (la, lo) -> kotlinx.serialization.json.JsonArray(listOf(kotlinx.serialization.json.JsonPrimitive(lo), kotlinx.serialization.json.JsonPrimitive(la))) }))
        put("step", stepNm)
    })

    /** Airport details; saved on the phone so the airport page works offline. */
    suspend fun airportInfo(id: String, files: Files? = null): JsonObject {
        val raw = runCatching { get("/api/airport/$id").also { r -> files?.let { f -> withContext(Dispatchers.IO) { f.write("apt-$id.json", r) } } } }
            .getOrElse { e -> files?.let { f -> withContext(Dispatchers.IO) { f.read("apt-$id.json") } } ?: throw e }
        return json.parseToJsonElement(raw).jsonObject
    }

    /** The FAA procedures for an airport this cycle: {"cycle", "plates": [{code, name, pdf}]}; saved for offline. */
    suspend fun plates(id: String, files: Files): JsonObject {
        val raw = runCatching { get("/api/plates/$id").also { r -> withContext(Dispatchers.IO) { files.write("plates-$id.json", r) } } }
            .getOrElse { e -> withContext(Dispatchers.IO) { files.read("plates-$id.json") } ?: throw e }
        return json.parseToJsonElement(raw).jsonObject
    }

    /** A plate's PDF, downloaded once per cycle into the phone's storage. */
    suspend fun plateFile(cycle: String, pdf: String): File = withContext(Dispatchers.IO) {
        val f = File(ctx.filesDir, "plates/$cycle/$pdf")
        if (f.exists() && f.length() > 0) return@withContext f
        f.parentFile?.mkdirs()
        http.newCall(Request.Builder().url(url("/api/plates/$cycle/$pdf")).build()).execute().use { r ->
            if (r.code == 401) throw SignInRequired()
            if (!r.isSuccessful) throw ServerError("Couldn't get that plate (${r.code})")
            val tmp = File(f.path + ".tmp")
            r.body!!.byteStream().use { input -> tmp.outputStream().use { input.copyTo(it) } }
            tmp.renameTo(f)
        }
        f
    }

    /** Fix, navaid and airport positions by name, for fitting plates to the map. */
    suspend fun resolve(ids: List<String>): Map<String, Pair<Double, Double>> {
        if (ids.isEmpty()) return emptyMap()
        val arr = json.parseToJsonElement(get("/api/resolve?ids=" + java.net.URLEncoder.encode(ids.joinToString(" "), "UTF-8"))).jsonArray
        return arr.mapNotNull { e ->
            val o = e.jsonObject
            val p = o["place"]?.takeIf { it !is kotlinx.serialization.json.JsonNull }?.jsonObject ?: return@mapNotNull null
            val tok = o["token"]?.jsonPrimitive?.content ?: return@mapNotNull null
            val la = p["lat"]?.jsonPrimitive?.content?.toDoubleOrNull() ?: return@mapNotNull null
            val lo = p["lon"]?.jsonPrimitive?.content?.toDoubleOrNull() ?: return@mapNotNull null
            tok to (la to lo)
        }.toMap()
    }

    /** Park a map style on the server and get its address back (MapLibre's offline downloader needs a web address). */
    suspend fun parkStyle(styleJson: String): String {
        val o = json.parseToJsonElement(post("/api/mobile/dl-style", json.parseToJsonElement(styleJson).jsonObject)).jsonObject
        return origin + o["path"]!!.jsonPrimitive.content + ".json"
    }

    /** The breadcrumb tracks saved on the server: [{id, name, startedAt, points, distanceNm}]. */
    suspend fun tracks(): List<io.github.coder747_8i.flightplan.data.TrackMeta> =
        json.decodeFromString(kotlinx.serialization.builtins.ListSerializer(io.github.coder747_8i.flightplan.data.TrackMeta.serializer()), get("/api/tracks"))

    suspend fun pushTrack(m: io.github.coder747_8i.flightplan.data.TrackMeta, gpx: String) {
        post("/api/tracks/${m.id}", buildJsonObject {
            put("id", m.id); put("name", m.name); put("startedAt", m.startedAt); put("points", m.points); put("distanceNm", m.distanceNm); put("gpx", gpx)
        })
    }

    /** Send the phone's points and get back the merge with the web's (see server/src/mobile.rs). */
    suspend fun syncPoints(pointsJson: String): String = post("/api/points/sync", buildJsonObject { put("points", json.parseToJsonElement(pointsJson)) })

    suspend fun pullTrack(id: String): String = get("/api/tracks/$id")

    suspend fun deleteTrack(id: String) = withContext(Dispatchers.IO) {
        http.newCall(Request.Builder().url(url("/api/tracks/$id")).delete().build()).execute().use(::check)
        Unit
    }

    companion object {
        const val COOKIE = "fp_session"

        fun normalize(input: String): String {
            var s = input.trim().trimEnd('/')
            if (s.isEmpty()) return ""
            if (!s.startsWith("http://") && !s.startsWith("https://")) s = "https://$s"
            return s
        }
    }
}

/** A small file cache in the app's private storage, for using the app offline. */
class Files(ctx: Context) {
    private val dir = File(ctx.filesDir, "cache").apply { mkdirs() }
    fun read(name: String): String? = File(dir, name).takeIf { it.exists() }?.readText()
    fun write(name: String, text: String) {
        val tmp = File(dir, "$name.tmp")
        tmp.writeText(text)
        tmp.renameTo(File(dir, name))
    }
}
