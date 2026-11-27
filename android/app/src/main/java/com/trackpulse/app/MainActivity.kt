package com.trackpulse.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.viewmodel.compose.viewModel
import com.trackpulse.app.data.ServiceLocator
import com.trackpulse.app.ui.NavGraph
import com.trackpulse.app.ui.SessionViewModel
import com.trackpulse.app.ui.SessionViewModelFactory
import com.trackpulse.app.ui.theme.TrackPulseTheme

val LocalSession = staticCompositionLocalOf<SessionViewModel> {
    error("SessionViewModel not provided")
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val (store, provider) = ServiceLocator.init(this)
        setContent {
            TrackPulseTheme {
                val session: SessionViewModel = viewModel(
                    factory = SessionViewModelFactory(application, store, provider)
                )
                CompositionLocalProvider(LocalSession provides session) {
                    NavGraph()
                }
            }
        }
    }
}
