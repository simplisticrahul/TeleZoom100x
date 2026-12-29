package com.telezoom.camera

import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.telezoom.camera.ui.CameraScreen
import com.telezoom.camera.ui.CameraViewModel
import com.telezoom.camera.ui.theme.TeleZoomTheme

class MainActivity : ComponentActivity() {

    private val viewModel: CameraViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        setContent {
            TeleZoomTheme {
                CameraScreen(viewModel = viewModel)
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            val state = viewModel.uiState.value
            if (state.hasCameraPermission && state.isCameraReady && !state.showGalleryViewer && !state.showSettingsSheet) {
                viewModel.onShutterPressed()
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }
}
