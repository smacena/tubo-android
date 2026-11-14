package com.tubo.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.tubo.android.data.Library
import kotlinx.coroutines.launch

/** "inscrever-se" / "inscrito": salva o canal no celular, sem conta. */
@Composable
fun SubscribeButton(channelUrl: String, name: String, avatar: String?, modifier: Modifier = Modifier) {
    val flow = remember(channelUrl) { Library.isSubscribed(channelUrl) }
    val subscribed by flow.collectAsState(initial = false)
    val scope = rememberCoroutineScope()
    val base = if (subscribed) {
        modifier.border(1.dp, MaterialTheme.colorScheme.outline)
    } else {
        modifier.background(MaterialTheme.colorScheme.primary)
    }
    Text(
        if (subscribed) "inscrito" else "inscrever-se",
        style = MaterialTheme.typography.labelLarge,
        color = if (subscribed) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.onPrimary,
        modifier = base
            .clickable {
                scope.launch {
                    if (subscribed) Library.unsubscribe(channelUrl) else Library.subscribe(channelUrl, name, avatar)
                }
            }
            .padding(horizontal = 14.dp, vertical = 8.dp),
    )
}
