package io.selfupdate.sample.kotlin

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.selfupdate.android.SelfUpdateKit
import io.selfupdate.compose.UpdatePrompt
import io.selfupdate.core.UpdateResult
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme {
                SampleScreen()
                UpdatePrompt()
            }
        }
    }
}

@Composable
private fun SampleScreen() {
    val state by SelfUpdateKit.stateFlow.collectAsState()
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf("") }

    Scaffold { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("Installed: ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.titleLarge)
            Text("State: ${state.type}")
            Text(message)
            Button(
                onClick = {
                    scope.launch {
                        message = when (val result = SelfUpdateKit.checkForUpdates()) {
                            is UpdateResult.Available -> "Found ${result.updateInfo.versionName}"
                            is UpdateResult.UpToDate -> "Up to date"
                            is UpdateResult.Error -> result.error.toString()
                        }
                    }
                },
            ) { Text("Check for updates") }
        }
    }
}
