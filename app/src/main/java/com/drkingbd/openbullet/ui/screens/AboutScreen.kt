package com.drkingbd.openbullet.ui.screens

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.drkingbd.openbullet.BuildConfig
import com.drkingbd.openbullet.R
import com.drkingbd.openbullet.model.AppShellUiState
import com.drkingbd.openbullet.ui.components.ObPanel
import com.drkingbd.openbullet.ui.components.ObStatusPill
import com.drkingbd.openbullet.ui.components.OpenBulletLogo
import com.drkingbd.openbullet.ui.theme.JetBrainsMonoFontFamily
import com.drkingbd.openbullet.ui.theme.ObTheme

@Composable
fun AboutScreen(
    shellState: AppShellUiState,
    modifier: Modifier = Modifier
) {
    val scroll = rememberScrollState()
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(scroll)
            .padding(16.dp),
        contentAlignment = Alignment.Center
    ) {
        ObPanel(
            backgroundColor = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier
                .widthIn(max = 580.dp)
                .fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OpenBulletLogo(
                    modifier = Modifier.size(56.dp),
                    centerBulletColor = MaterialTheme.colorScheme.primary,
                    contentDescription = stringResource(R.string.cd_app_logo)
                )
                Text(
                    text = "OpenBullet ${BuildConfig.VERSION_NAME}",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Modern Adaptive Android Workstation",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = "API ${Build.VERSION.SDK_INT}  ·  ${shellState.configsCount} CFGs  ·  ${shellState.hitsCount} Hits",
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontFeatureSettings = "tnum"
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)
                ArchitectureRow("UI", "Jetpack Compose / Material 3 Adaptive")
                ArchitectureRow("Architecture", "UDF + Domain UseCases + DI Container")
                ArchitectureRow("Database", "Room (SQLite) + File-Backed Wordlists")
                ArchitectureRow("Background", "WorkManager Foreground DataSync")
                ArchitectureRow("Networking", "OkHttp + Retrofit + Moshi")
                ArchitectureRow("Scanning", shellState.nativeEngineBanner.ifEmpty { "NDK C++17 / JVM Fallback" })
                ArchitectureRow("Package", BuildConfig.APPLICATION_ID)
            }
        }
    }
}

@Composable
private fun ArchitectureRow(layer: String, tech: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(layer, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(12.dp))
        Text(
            tech,
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f)
        )
    }
}
