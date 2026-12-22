package com.xjb.linti

import android.os.Bundle
import android.view.KeyEvent
import android.widget.EditText
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xjb.linti.ui.LintiRoot
import com.xjb.linti.ui.LintiViewModel
import com.xjb.linti.ui.VolumeKeyDispatcher
import com.xjb.linti.ui.theme.LintiTheme
import com.xjb.linti.ui.theme.LintiPageBackground

class MainActivity : ComponentActivity() {
    private val viewModel: LintiViewModel by viewModels {
        val app = application as LintiApp
        LintiViewModel.Factory(app, app.container)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            val app = application as LintiApp
            val appearanceConfig by app.container.quizPreferences.appearanceConfig.collectAsStateWithLifecycle()
            LintiTheme(appearanceConfig = appearanceConfig) {
                LintiPageBackground {
                    LintiRoot(viewModel)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.onAppResumed()
    }

    private fun isImeVisible(): Boolean =
        ViewCompat.getRootWindowInsets(window.decorView)?.isVisible(WindowInsetsCompat.Type.ime()) == true

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (event != null &&
            currentFocus !is EditText &&
            VolumeKeyDispatcher.dispatchKeyEvent(
                keyCode = keyCode,
                action = KeyEvent.ACTION_DOWN,
                repeatCount = event.repeatCount,
                metaState = event.metaState,
                inputFocused = isImeVisible(),
            )
        ) {
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (event != null &&
            currentFocus !is EditText &&
            VolumeKeyDispatcher.dispatchKeyEvent(
                keyCode = keyCode,
                action = KeyEvent.ACTION_UP,
                repeatCount = event.repeatCount,
                metaState = event.metaState,
                inputFocused = isImeVisible(),
            )
        ) {
            return true
        }
        return super.onKeyUp(keyCode, event)
    }
}
