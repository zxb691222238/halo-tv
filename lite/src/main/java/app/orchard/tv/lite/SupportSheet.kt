package app.orchard.tv.lite

import android.content.Context
import android.view.KeyEvent

internal class SupportSheet(context: Context, close: () -> Unit, unlock: (() -> Unit) -> Unit) : Sheet(context, close) {
    private val support = SupportView(context, SupportCodes(R.raw.donate_wechat, R.drawable.lite_contact_wechat,
        R.drawable.lite_contact_douyin, R.drawable.lite_contact_xiaohongshu),
        phone = { PhoneServer.address(context.applicationContext) }, qr = { PhoneServer.qr(it, 5) },
        unlockFeedback = unlock, close = close)
    init {
        setBackgroundColor(0xFF1D2A3A.toInt())
        addView(support, LayoutParams(-1, -1))
    }

    override fun onKey(e: KeyEvent): Boolean {
        if (e.keyCode != KeyEvent.KEYCODE_BACK && e.keyCode != KeyEvent.KEYCODE_ESCAPE) return false
        if (e.action == KeyEvent.ACTION_UP && !e.isCanceled) support.back()
        return true
    }
}
