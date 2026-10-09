package app.squitter

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import app.squitter.ui.SquitterScreen
import app.squitter.ui.SquitterViewModel
import app.squitter.ui.theme.SquitterTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        val container = (application as SquitterApp).container
        setContent {
            SquitterTheme {
                val vm = viewModel { SquitterViewModel(
                        repository = container.repository,
                        photos = container.photos,
                        initialCamera = container.cameraStore.load(),
                        saveCamera = container.cameraStore::save,
                    ) }
                SquitterScreen(vm)
            }
        }
    }
}
