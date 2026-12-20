package com.xjb.linti

import android.os.Bundle
import android.view.KeyEvent
import android.widget.EditText
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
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

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (event != null &&
            currentFocus !is EditText &&
            VolumeKeyDispatcher.dispatchKeyEvent(keyCode, KeyEvent.ACTION_DOWN, event.repeatCount)
        ) {
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (event != null &&
            currentFocus !is EditText &&
            VolumeKeyDispatcher.dispatchKeyEvent(keyCode, KeyEvent.ACTION_UP, event.repeatCount)
        ) {
            return true
        }
        return super.onKeyUp(keyCode, event)
    }
}
