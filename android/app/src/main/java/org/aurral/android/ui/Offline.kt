package org.aurral.android.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * "Are you offline?" bubble shown under the On phone switch, its arrow pointing at the switch.
 * [arrowEnd] is the distance from the right edge to the middle of the switch.
 */
@Composable
fun OfflinePrompt(visible: Boolean, arrowEnd: Dp, modifier: Modifier = Modifier) {
    AnimatedVisibility(visible, modifier, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalAlignment = Alignment.End) {
            Canvas(Modifier.padding(end = (arrowEnd - 12.dp - 9.dp).coerceAtLeast(0.dp)).size(18.dp, 10.dp)) {
                val arrow = Path().apply {
                    moveTo(size.width / 2, 0f)
                    lineTo(size.width, size.height)
                    lineTo(0f, size.height)
                    close()
                }
                drawPath(arrow, Glass.Aqua)
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .background(Glass.Selected)
                    .border(1.dp, Glass.Aqua, RoundedCornerShape(6.dp))
                    .padding(start = 16.dp, end = 8.dp, top = 14.dp, bottom = 6.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.CloudOff, null, Modifier.size(20.dp), tint = Glass.Sky)
                    Spacer(Modifier.width(10.dp))
                    Text("Are you offline?", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Glass.Text)
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "Aurral isn't answering. Would you like to switch to On phone?",
                    fontSize = 14.sp,
                    color = Glass.Muted,
                    modifier = Modifier.padding(end = 8.dp),
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { Library.promptDismissed = true }) { Text("Not now", color = Glass.Muted) }
                    Button(
                        onClick = { Library.phoneOnly = true },
                        colors = ButtonDefaults.buttonColors(containerColor = Glass.Aqua, contentColor = Glass.Text),
                    ) {
                        Icon(Icons.Filled.PhoneAndroid, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Switch to On phone")
                    }
                }
            }
        }
    }
}
