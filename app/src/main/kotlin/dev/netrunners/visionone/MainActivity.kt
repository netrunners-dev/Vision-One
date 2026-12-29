package dev.netrunners.visionone

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dev.netrunners.visionone.ui.VisionOneScreen
import dev.netrunners.visionone.ui.VisionOneTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0))
        val graph = (application as VisionOneApp).graph
        setContent { VisionOneTheme { VisionOneScreen(graph) } }
    }

    override fun onStart() {
        super.onStart()
        val graph = (application as VisionOneApp).graph
        graph.permissions.visible = true
        // Reconnects to glasses that were paired before. The first connection waits for the user.
        graph.reconnect(this)
    }

    override fun onStop() {
        (application as VisionOneApp).graph.permissions.visible = false
        super.onStop()
    }
}
