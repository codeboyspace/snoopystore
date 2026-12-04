package com.quackkey.quickpeek

import android.os.Bundle
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.content.ComponentName
import android.security.advancedprotection.AdvancedProtectionManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.quackkey.quickpeek.data.PrivateImageStore
import com.quackkey.quickpeek.data.QuickPeekDatabase
import com.quackkey.quickpeek.data.QuickPeekRepository
import com.quackkey.quickpeek.settings.QuickPeekSettings
import com.quackkey.quickpeek.ui.QuickPeekApp
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var accessibilityServiceEnabled by mutableStateOf(false)
    private val settings by lazy { QuickPeekSettings(applicationContext) }
    private val repository by lazy {
        QuickPeekRepository(
            database = QuickPeekDatabase.get(applicationContext),
            imageStore = PrivateImageStore(applicationContext),
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val advancedProtectionEnabled = if (Build.VERSION.SDK_INT >= 36) {
            try {
                getSystemService(AdvancedProtectionManager::class.java)
                    ?.isAdvancedProtectionEnabled == true
            } catch (_: SecurityException) {
                false
            }
        } else {
            false
        }
        setContent {
            val preferences by settings.preferences.collectAsState(initial = null)
            val scope = rememberCoroutineScope()
            val current = preferences
            if (current == null) {
                androidx.compose.material3.CircularProgressIndicator()
            } else if (!current.consentGiven) {
                OnboardingScreen(
                    advancedProtectionEnabled = advancedProtectionEnabled,
                    onAccept = {
                        scope.launch { settings.setConsentGiven(true) }
                    },
                    onOpenAccessibilitySettings = {
                        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    },
                    onOpenBatterySettings = {
                        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                            data = Uri.parse("package:$packageName")
                        })
                    },
                )
            } else {
                QuickPeekApp(
                    repository = repository,
                    settings = settings,
                    accessibilityServiceEnabled = accessibilityServiceEnabled,
                    onDisableForPayment = {
                        sendBroadcast(
                            Intent(ACTION_DISABLE_FOR_PAYMENT).setPackage(packageName),
                        )
                        Toast.makeText(
                            this,
                            "QuickPeek is turning off. Re-enable it in Accessibility settings after payment.",
                            Toast.LENGTH_LONG,
                        ).show()
                        accessibilityServiceEnabled = false
                    },
                    onOpenAccessibilitySettings = {
                        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val service = ComponentName(this, QuickPeekAccessibilityService::class.java)
        val enabled = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ).orEmpty()
        accessibilityServiceEnabled = enabled.split(':').any {
            ComponentName.unflattenFromString(it) == service
        }
    }
}

@androidx.compose.runtime.Composable
private fun OnboardingScreen(
    advancedProtectionEnabled: Boolean,
    onAccept: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenBatterySettings: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(28.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("QuickPeek", style = MaterialTheme.typography.headlineLarge)
        Text(
            "Press a volume key while using another app to show your offline image lists.",
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            "Accessibility access disclosure",
            style = MaterialTheme.typography.titleSmall,
        )
        Text(
            "QuickPeek requests Accessibility only to receive volume-key down events and draw a floating overlay. It does not read window content, passwords, messages, or screen text. It does not collect or share accessibility data. Pressing volume still changes the system volume.",
            style = MaterialTheme.typography.bodyLarge,
        )
        if (advancedProtectionEnabled) {
            Text(
                "Advanced Protection is enabled. Android restricts Accessibility access to verified accessibility tools on devices using this feature. QuickPeek intentionally does not declare itself an accessibility tool, so the volume trigger cannot work until Advanced Protection no longer blocks it.",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        Text(
            "On Android 13+ sideloaded installs, an installer’s “Restricted setting” dialog may block accessibility access. If shown, open App info, allow restricted settings, then enable QuickPeek.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            "Aggressive battery managers can stop the service after reboot or background cleanup. Use App info > Battery > Allow unrestricted use if prompts or device behavior require it.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Button(onClick = onAccept) {
            Text("I understand and consent")
        }
        TextButton(onClick = onOpenAccessibilitySettings) {
            Text("Open Accessibility settings")
        }
        TextButton(onClick = onOpenBatterySettings) {
            Text("Open app battery settings")
        }
    }
}
