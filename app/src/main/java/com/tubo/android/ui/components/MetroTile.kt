package com.tubo.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Bloco quadrado colorido no estilo "Live Tile" do Windows Phone:
 * ícone grande, nome embaixo à esquerda e um número (contador) no canto.
 */
@Composable
fun MetroTile(
    label: String,
    icon: ImageVector,
    count: Int?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
) {
    Box(
        modifier
            .aspectRatio(1f)
            .metroTilt()
            .background(color)
            .clickable(onClick = onClick),
    ) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.align(Alignment.Center).size(44.dp))
        if (count != null && count > 0) {
            Text(
                if (count > 999) "999+" else count.toString(),
                color = Color.White,
                fontSize = 28.sp,
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
            )
        }
        Text(
            label,
            color = Color.White,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.align(Alignment.BottomStart).padding(8.dp),
        )
    }
}
