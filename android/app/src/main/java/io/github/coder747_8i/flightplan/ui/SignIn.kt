package io.github.coder747_8i.flightplan.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.coder747_8i.flightplan.FlightModel
import io.github.coder747_8i.flightplan.net.Server
import kotlinx.coroutines.launch

/**
 * Sign in to the Flightplan server with the account password, the same as the web app.
 * Step one finds the server (and its greeting), step two takes the password.
 */
/** The owner's server: filled in on first start, and can still be changed. */
const val DEFAULT_SERVER = "https://flightplan.mitchellshomelab.org"

@Composable
fun SignInScreen(model: FlightModel) {
    val scope = rememberCoroutineScope()
    var address by remember { mutableStateOf(model.server.origin.ifEmpty { DEFAULT_SERVER }) }
    var status by remember { mutableStateOf<Server.Status?>(null) }
    var name by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun findServer() {
        busy = true; error = null
        scope.launch {
            try {
                model.server.origin = address
                address = model.server.origin
                val s = model.server.status()
                if (!s.configured) error = "That server has no password yet. Finish its setup in a browser first."
                else status = s
            } catch (e: Exception) {
                error = "Couldn't reach ${model.server.origin}: ${e.message ?: "no answer"}"
            } finally { busy = false }
        }
    }

    fun signIn() {
        busy = true; error = null
        scope.launch {
            try {
                model.signIn(address, name, password)
            } catch (e: Exception) {
                error = e.message ?: "Sign-in failed"
            } finally { busy = false }
        }
    }

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).systemBarsPadding().imePadding()
            .verticalScroll(rememberScrollState()).padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Spacer(Modifier.height(48.dp))
        Text("Flightplan", fontSize = 34.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        Text("Cockpit", fontSize = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(36.dp))
        val s = status
        Column(Modifier.widthIn(max = 420.dp).fillMaxWidth()) {
            if (s == null) {
                Text("Your Flightplan server", fontWeight = FontWeight.SemiBold)
                Text(
                    "The address you open the web app at, like flightplan.example.com, or the server's address on your home network.",
                    fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    address, { address = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Server address") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(onGo = { findServer() }),
                )
                Spacer(Modifier.height(16.dp))
                Button(::findServer, Modifier.fillMaxWidth().height(52.dp), enabled = !busy && address.isNotBlank()) { Text("Continue") }
            } else {
                Text(if (s.name.isNotEmpty()) "Welcome back, ${s.name}" else "Sign in", fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                Text(model.server.origin, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(14.dp))
                if (s.multi) {
                    OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Your name") })
                    Spacer(Modifier.height(8.dp))
                }
                OutlinedTextField(
                    password, { password = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Password") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(onGo = { signIn() }),
                )
                Spacer(Modifier.height(16.dp))
                Button(::signIn, Modifier.fillMaxWidth().height(52.dp), enabled = !busy && password.isNotEmpty()) { Text("Sign in") }
                androidx.compose.material3.TextButton({ status = null; password = "" }) { Text("Use a different server") }
            }
            if (busy) { Spacer(Modifier.height(12.dp)); CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally)) }
            error?.let { Spacer(Modifier.height(12.dp)); Text(it, color = Cockpit.red, fontSize = 14.sp) }
        }
    }
}
