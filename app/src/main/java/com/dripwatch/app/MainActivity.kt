package com.dripwatch.app

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import com.dripwatch.app.ui.DripMonitorScreen
import com.dripwatch.app.ui.theme.DripWatchTheme
import com.dripwatch.app.viewmodel.DripMonitorViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        setContent {
            DripWatchTheme {
                val vm: DripMonitorViewModel = viewModel()
                DripMonitorScreen(viewModel = vm)
            }
        }
    }
}
