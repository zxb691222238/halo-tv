package app.orchard.tv.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.orchard.tv.system.DirectionalKeyFilter

/** A Compose dialog owns a separate window and does not dispatch through MainActivity. */
@Composable
internal fun RemoteDialog(
    onDismissRequest: () -> Unit,
    properties: DialogProperties = DialogProperties(),
    content: @Composable () -> Unit,
) {
    Dialog(onDismissRequest = onDismissRequest, properties = properties) {
        val keys = remember { DirectionalKeyFilter() }
        Box(Modifier.onPreviewKeyEvent { keys.consumes(it.nativeKeyEvent) }, propagateMinConstraints = true) {
            content()
        }
    }
}
