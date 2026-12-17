package io.github.coder747_8i.flightplan.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.coder747_8i.flightplan.FlightModel
import io.github.coder747_8i.flightplan.data.TrackMeta
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val dateFmt = DateTimeFormatter.ofPattern("MMM d, yyyy HH:mm").withZone(ZoneId.systemDefault())
private fun TrackMeta.line() = "${dateFmt.format(Instant.ofEpochMilli(startedAt))} · %.1f nm · %,d points".format(distanceNm, points)

@Composable
fun TracksPanel(model: FlightModel) {
    val ctx = LocalContext.current
    val rec by model.tracks.recording.collectAsState()
    val saved by model.tracks.saved.collectAsState()
    val auto by model.trackAuto.collectAsState()
    val signedIn by model.signedIn.collectAsState()
    val scope = rememberCoroutineScope()
    val gray = MaterialTheme.colorScheme.onSurfaceVariant
    var remote by remember { mutableStateOf<List<TrackMeta>?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var exporting by remember { mutableStateOf<String?>(null) }

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { model.importTrack(it) } }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/gpx+xml")) { uri ->
        val id = exporting
        if (uri != null && id != null) model.tracks.gpx(id)?.let { g ->
            runCatching { ctx.contentResolver.openOutputStream(uri)!!.use { it.write(g.toByteArray()) } }
                .onSuccess { model.message.value = "Saved the GPX file" }.onFailure { model.message.value = "Couldn't save: ${it.message}" }
        }
        exporting = null
    }

    Column(Modifier.verticalScroll(rememberScrollState())) {
        SectionTitle("Breadcrumbs")
        val r = rec
        if (r != null) {
            Text("Recording ${r.name}", Modifier.padding(horizontal = 18.dp), fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
            Text("%,d points · %.1f nm".format(r.points, r.distanceNm) + if (r.auto) " · started by itself when you got moving" else "", Modifier.padding(horizontal = 18.dp), fontSize = 13.sp, color = gray)
            Row(Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) { Button({ model.stopRecording() }) { Text("Stop and save") } }
        } else {
            Row(Modifier.padding(horizontal = 14.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ model.startRecording() }) { Text("Start recording") }
                OutlinedButton({ importer.launch(arrayOf("*/*")) }) { Text("Import a file") }
            }
        }
        ToggleRow("Record by itself", auto, "Starts above 40 kt, stops after 5 minutes parked, and sends it to the server") { model.setTrackAuto(it) }
        Text("Import reads GPX, KML (FltPlan Go, Google Earth), CSV, JSON and plain text lists of coordinates, and replays it on the map.", Modifier.padding(horizontal = 18.dp), fontSize = 12.sp, color = gray)

        SectionTitle("On this phone")
        if (saved.isEmpty()) Text("Nothing recorded yet.", Modifier.padding(horizontal = 18.dp), fontSize = 14.sp, color = gray)
        for (t in saved) {
            Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 6.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(t.name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    Text(t.line(), fontSize = 12.sp, color = gray)
                }
                IconButton({ model.play(t.id) }) { Icon(Icons.Filled.PlayArrow, "Play back") }
                if (signedIn) IconButton({ if (!t.pushed) model.pushTrack(t.id) else model.message.value = "Already on the server" }) {
                    Icon(if (t.pushed) Icons.Filled.CloudDone else Icons.Filled.CloudUpload, if (t.pushed) "On the server" else "Send to server")
                }
                IconButton({ exporting = t.id; exporter.launch(t.name.replace(Regex("[^A-Za-z0-9 _-]"), "").ifBlank { "track" } + ".gpx") }) { Icon(Icons.Filled.SaveAlt, "Save as GPX file") }
                IconButton({ model.deleteTrack(t.id, fromServer = false) }) { Icon(Icons.Filled.Delete, "Delete") }
            }
        }

        if (signedIn) {
            SectionTitle("On the server")
            Row(Modifier.padding(horizontal = 14.dp)) {
                OutlinedButton({ scope.launch { err = null; remote = runCatching { model.serverTracks() }.getOrElse { err = it.message; null } } }) { Text("Look for tracks not on this phone") }
            }
            err?.let { Text(it, Modifier.padding(horizontal = 18.dp), color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
            remote?.let { list ->
                if (list.isEmpty()) Text("Everything on the server is already here.", Modifier.padding(horizontal = 18.dp, vertical = 4.dp), fontSize = 14.sp, color = gray)
                for (t in list) Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(t.name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Text(t.line(), fontSize = 12.sp, color = gray)
                    }
                    IconButton({ model.pullTrack(t); remote = list - t }) { Icon(Icons.Filled.CloudDownload, "Download") }
                }
            }
        }
        Spacer(Modifier.height(20.dp))
    }
}
