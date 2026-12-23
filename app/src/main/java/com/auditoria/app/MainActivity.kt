package com.auditoria.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.auditoria.app.ui.theme.AuditoriaTheme
import com.auditoria.modes.studio.StudioViewModel

/** Punto de entrada Android. La composición de modos vive en [AuditoriaApp]. */
class MainActivity : ComponentActivity() {

    private val studioViewModel: StudioViewModel by viewModels {
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                StudioViewModel((application as AuditoriaApplication).studioDependencies) as T
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AuditoriaTheme {
                AuditoriaApp(viewModel = studioViewModel)
            }
        }
    }

    /** Al pasar a segundo plano el proceso puede morir sin aviso: se persiste lo pendiente ahora. */
    override fun onStop() {
        studioViewModel.flushBlocking()
        super.onStop()
    }
}
