package de.davscha.mixmastercl

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import de.davscha.mixmastercl.ui.MainScreen
import de.davscha.mixmastercl.ui.MixTheme
import de.davscha.mixmastercl.ui.MixViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MixTheme {
                val vm: MixViewModel = viewModel()
                MainScreen(vm)
            }
        }
    }
}
