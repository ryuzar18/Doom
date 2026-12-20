package com.ishar.doom

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun RemoteControlsOverlay(
    browserFrame: BrowserFrame,
    onBack: () -> Unit,
) {
    val firstControlRequester = remember { FocusRequester() }

    LaunchedEffect(browserFrame) {
        firstControlRequester.requestFocus()
    }
    DisposableEffect(browserFrame) {
        onDispose { browserFrame.restoreWebViewFocus() }
    }

    androidx.compose.foundation.layout.Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.72f))
            .testTag("remote_controls_overlay"),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.82f),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            shadowElevation = 8.dp,
        ) {
            Column(
                modifier = Modifier.padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                Text(
                    text = "Kontrol TV",
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        onClick = browserFrame::toggleVirtualPointer,
                        modifier = Modifier
                            .weight(1f)
                            .focusRequester(firstControlRequester)
                            .testTag("remote_pointer_toggle"),
                    ) {
                        Text(if (browserFrame.virtualPointerEnabled) "Matikan pointer" else "Aktifkan pointer")
                    }
                    Button(
                        onClick = browserFrame::toggleVideoPlayback,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("remote_play_pause"),
                    ) {
                        Text("Putar / Jeda")
                    }
                    Button(
                        onClick = onBack,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("remote_back"),
                    ) {
                        Text("Kembali")
                    }
                }
                Text(
                    text = "Tekan Menu untuk menutup panel. Pointer mati: Atas/Bawah menggulir linimasa; di pemutar video, Atas/Bawah pindah video.",
                    color = Color(0xFFAFBBCB),
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}
