package io.github.coder747_8i.flightplan

import android.Manifest
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import io.github.coder747_8i.flightplan.ui.FlightTheme
import io.github.coder747_8i.flightplan.ui.MainScreen
import io.github.coder747_8i.flightplan.ui.SignInScreen

class MainActivity : ComponentActivity() {
    private val model: FlightModel by viewModels()

    private val askLocation = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted.values.any { it }) model.startGps()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // light status bar icons: the data strip behind them is always dark
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        // the whole phone is map: status and navigation bars come back with a swipe from an edge
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        // a moving map must not go dark in flight
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        askLocation.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        setContent {
            val night by model.night.collectAsState()
            val signedIn by model.signedIn.collectAsState()
            FlightTheme(night) {
                if (signedIn) MainScreen(model) else SignInScreen(model)
            }
        }
    }
}
