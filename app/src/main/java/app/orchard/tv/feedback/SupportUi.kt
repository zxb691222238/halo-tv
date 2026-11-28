package app.orchard.tv.feedback

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.DialogProperties
import app.orchard.tv.HomeViewModel
import app.orchard.tv.Overlay
import app.orchard.tv.R
import app.orchard.tv.ui.components.RemoteDialog
import app.orchard.tv.ui.components.liquidGlass
import app.orchard.tv.ui.wallpaper.GalleryImmersive
import app.orchard.tv.wallpaper.PhoneServer

@Composable
internal fun SupportHost(vm: HomeViewModel) {
    val route = vm.overlay as? Overlay.Support ?: return
    if (!vm.resumed || vm.screensaverVisible) return
    val backToPanel = { vm.overlay = Overlay.ControlCenter(focusSupport = true) }
    // Android's system Back and the page's header must pop the same level, including QR zoom.
    var view by remember { mutableStateOf<SupportView?>(null) }
    RemoteDialog(onDismissRequest = { view?.back() ?: backToPanel() },
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false, decorFitsSystemWindows = false)) {
        GalleryImmersive()
        AndroidView(modifier = Modifier.fillMaxSize().liquidGlass(0.dp, translucent = true), factory = { context ->
            SupportView(context, SupportCodes(R.drawable.donate_wechat, R.drawable.contact_wechat_clean,
                R.drawable.contact_douyin_clean, R.drawable.contact_xiaohongshu_clean),
                phone = { PhoneServer.start(context.applicationContext) }, qr = { PhoneServer.qr(it, 8) },
                unlockFeedback = { enter ->
                    vm.whenUnlocked {
                        // A PIN replaces this window. Open the destination in its new instance.
                        if (vm.overlay is Overlay.Support) enter()
                        else vm.overlay = Overlay.Support(startInFeedback = true)
                    }
                }, close = backToPanel, startInFeedback = route.startInFeedback).also { view = it }
        }, onRelease = { view = null })
    }
}
