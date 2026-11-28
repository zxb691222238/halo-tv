package app.orchard.tv.island

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.orchard.tv.R
import app.orchard.tv.ui.components.Pressable
import app.orchard.tv.ui.components.RemoteDialog
import app.orchard.tv.ui.theme.Glyph
import app.orchard.tv.ui.theme.GlyphIcon
import app.orchard.tv.ui.theme.Palette
import app.orchard.tv.ui.theme.Type

/** The capsule owns both the subscription and the thumbnail used in this D-pad window. */
@Composable
internal fun IslandMusicPanel(track: IslandTrack, artwork: ImageBitmap?, source: String, onClose: () -> Unit) {
    val context = LocalContext.current
    val main = remember { FocusRequester() }
    val close = remember { FocusRequester() }
    val middle = if (track.playing) MusicCommand.Pause else MusicCommand.Play
    val middleEnabled = middle.available(track.actions, track.playing)
    val card = RoundedCornerShape(22.dp)
    RemoteDialog(onDismissRequest = onClose) {
        var panelHasFocus by remember { mutableStateOf(false) }
        Column(Modifier.onFocusChanged { panelHasFocus = it.hasFocus }.focusGroup()
            .width(360.dp).clip(card).background(Color(0xFF192231))
            .border(1.dp, Color(0x554E6680), card).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(Modifier.size(54.dp).clip(RoundedCornerShape(10.dp)).background(Palette.Fill), contentAlignment = Alignment.Center) {
                    if (artwork != null) Image(artwork, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    else GlyphIcon(Glyph.Play, Palette.Label, 22.dp)
                }
                Column(Modifier.weight(1f)) {
                    BasicText(stringResource(R.string.island_media_controls), style = Type.Caption.copy(color = Palette.SecondaryLabel))
                    BasicText(track.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = Type.Headline.copy(color = Palette.Label))
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(MusicCommand.Previous, middle, MusicCommand.Next).forEach { cmd ->
                    PanelButton(stringResource(cmd.label), Modifier.weight(1f), cmd.available(track.actions, track.playing),
                        if (cmd == middle) main else null) { track.send(context, source, cmd) }
                }
            }
            PanelButton(stringResource(R.string.island_media_collapse), Modifier.fillMaxWidth(), true, close, onClose)
        }
        LaunchedEffect(track.controller.sessionToken, panelHasFocus, middleEnabled) {
            if (!panelHasFocus) {
                withFrameNanos { }
                runCatching { (if (middleEnabled) main else close).requestFocus() }
            }
        }
    }
}

@Composable
private fun PanelButton(text: String, modifier: Modifier, enabled: Boolean, focus: FocusRequester?, press: () -> Unit) {
    Pressable(onClick = press, modifier = modifier, enabled = enabled, focusRequester = focus, focusedScale = 1.035f) { state ->
        Box(Modifier.fillMaxWidth().height(38.dp).background(if (state.focused) Palette.Focus else Palette.FillStrong,
            RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
            val color = if (!enabled) Palette.TertiaryLabel else if (state.focused) Palette.OnFocus else Palette.Label
            BasicText(text, style = Type.Callout.copy(color = color), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
