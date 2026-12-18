package org.spectra.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import org.spectra.app.service.NodeService
import org.spectra.app.service.NodeStarter
import org.spectra.app.ui.SpectraApp
import org.spectra.app.ui.theme.SpectraTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        NodeStarter.start(applicationContext)
        NodeService.start(applicationContext)
        setContent {
            SpectraTheme {
                SpectraApp()
            }
        }
    }
}
