package app.orchard.tv.feedback

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import app.orchard.tv.BuildConfig
import app.orchard.tv.R
import app.orchard.tv.wallpaper.PhoneServer
import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.Executor

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "zh-rCN-w960dp-h540dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SupportViewTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val codes = SupportCodes(R.drawable.donate_wechat, R.drawable.contact_wechat_clean,
        R.drawable.contact_douyin_clean, R.drawable.contact_xiaohongshu_clean)
    private val fixture = "http://192.0.2.1:8790/example/"
    private fun open(phone: () -> String? = { fixture }, auth: (() -> Unit) -> Unit = { it() },
                     close: () -> Unit = {}, executor: Executor = Executor { it.run() },
                     makeQr: (String) -> Bitmap = { PhoneServer.qr(it, 5) }) =
        SupportView(context, codes, phone, makeQr, auth, close, executor).apply { setBackgroundColor(0xFF1D2A3A.toInt()) }

    private fun layout(page: View, w: Int = 1672, h: Int = 941) {
        val width = View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY)
        val height = View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)
        page.measure(width, height); page.layout(0, 0, w, h)
        shadowOf(Looper.getMainLooper()).idle()
        page.measure(width, height); page.layout(0, 0, w, h)
    }
    private fun children(root: View): List<View> = listOf(root) + if (root is ViewGroup)
        (0 until root.childCount).flatMap { children(root.getChildAt(it)) } else emptyList()
    private fun button(page: View, tag: String) = requireNotNull(page.findViewWithTag<View>(tag))
    private fun select(view: View, action: Int) = view.dispatchKeyEvent(KeyEvent(action, KeyEvent.KEYCODE_DPAD_CENTER))
    private fun click(view: View) { view.requestFocus(); select(view, KeyEvent.ACTION_DOWN); select(view, KeyEvent.ACTION_UP) }
    private fun drawn(view: View): Bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        .also { view.draw(Canvas(it)) }
    private fun decode(bitmap: Bitmap): String {
        val w = bitmap.width; val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        return QRCodeReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(w, h, pixels)))).text
    }
    private fun save(view: View, name: String) {
        val folder = File("build/reports/support-preview/" + BuildConfig.FLAVOR).apply { mkdirs() }
        val bitmap = drawn(view)
        File(folder, name + ".png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }

    @Test fun remoteBackReturnsToTheSameCardAndAnOrphanLiftCannotOpenTheNextPage() {
        var closed = 0
        var requested = 0
        val page = open(phone = { requested++; fixture }, close = { closed++ })
        layout(page)
        assertEquals("feedback", page.findFocus().tag)
        val contact = button(page, "contact")
        assertSame(contact, page.focusSearch(button(page, "feedback"), View.FOCUS_LEFT))
        click(contact)
        layout(page)
        val wechat = button(page, "code-" + codes.wechat)
        assertSame(wechat, page.findFocus())
        select(wechat, KeyEvent.ACTION_UP)
        assertNull(page.findViewWithTag<View>("zoom-back"))
        click(wechat)
        layout(page)
        assertEquals("zoom-back", page.findFocus().tag)
        page.back(); layout(page)
        assertEquals(wechat.tag, page.findFocus().tag)
        page.back(); layout(page)
        assertEquals("contact", page.findFocus().tag)
        assertEquals(0, requested)
        page.back()
        assertEquals(1, closed)
    }

    @Test fun diagnosticCodeUsesPhonePageAndOfflineCodeUsesPublicFormAndMatchingInstructions() {
        for (local in listOf(true, false)) {
            var grant: (() -> Unit)? = null
            var requested = 0
            val page = open(phone = { requested++; if (local) fixture else null }, auth = { grant = it })
            layout(page)
            click(button(page, "feedback"))
            assertEquals(0, requested)
            grant!!.invoke()
            layout(page)
            val image = children(page).filterIsInstance<ImageView>().single { it.contentDescription == context.getString(R.string.support_scan) }
            val white = image.parent as View
            assertEquals(white.width, white.height)
            assertEquals(if (local) fixture + GithubFeedback.PHONE_PATH else GithubFeedback.URL, decode(drawn(white)))
            val words = children(page).filterIsInstance<TextView>().map { it.text.toString() }
            assertTrue(context.getString(if (local) R.string.support_step_copy else R.string.support_direct_reason) in words)
            assertFalse(context.getString(if (local) R.string.support_direct_reason else R.string.support_step_copy) in words)
            assertEquals(1, requested)
            page.back(); layout(page)
            assertEquals("feedback", page.findFocus().tag)
        }
    }

    @Test fun newWindowAfterParentPinOpensFeedbackAndBackReturnsToSupport() {
        var requested = 0
        val page = SupportView(context, codes, { requested++; fixture }, { PhoneServer.qr(it, 5) },
            { it() }, {}, Executor { it.run() }, startInFeedback = true)
        layout(page)
        assertEquals(1, requested)
        assertEquals("return", page.findFocus().tag)
        assertNull(page.findViewWithTag<View>("contact"))
        page.back(); layout(page)
        assertEquals("feedback", page.findFocus().tag)
        assertNotNull(page.findViewWithTag<View>("contact"))
    }

    @Test fun lateWorkAndFailedQrCannotTrapTheViewer() {
        val tasks = mutableListOf<Runnable>()
        val requests = mutableListOf<String>()
        var offline = false
        val page = open(executor = Executor { tasks += it }, makeQr = { url ->
            requests += url
            if (!offline) error("test encoder")
            PhoneServer.qr(url, 4)
        })
        fun drain() { tasks.toList().also { tasks.clear() }.forEach { it.run() }; layout(page) }
        layout(page)
        click(button(page, "feedback")); layout(page)
        page.back(); layout(page); drain()
        assertTrue(requests.isEmpty())
        click(button(page, "feedback")); layout(page); drain()
        val retry = button(page, "retry")
        offline = true
        click(retry); layout(page); drain()
        assertNull(page.findViewWithTag<View>("retry"))
        assertTrue(children(page).filterIsInstance<ImageView>().any { it.contentDescription == context.getString(R.string.support_scan) && it.drawable != null })
        page.back(); layout(page)
        assertEquals("feedback", page.findFocus().tag)
    }

    @Test fun realViewsFitAtTvSizesAndKeepTheAttributionRuleOnTheButtonEdge() {
        for ((w, h) in listOf(1672 to 941, 1280 to 720, 1024 to 768)) {
            val page = open()
            fun capture(name: String) {
                layout(page, w, h)
                val bounds = children(page).filterIsInstance<TextView>()
                for (label in bounds) {
                    val l = requireNotNull(label.layout)
                    assertTrue(label.text.toString(), l.lineCount > 0 && l.getLineEnd(l.lineCount-1) == label.text.length)
                    assertTrue(label.text.toString(), l.height <= label.height + 2)
                }
                if (w == 1672) save(page, name)
            }
            capture("support")
            val contact = button(page, "contact")
            val stage = contact.parent as ViewGroup
            val rule = children(stage).single { it.javaClass == View::class.java && it.parent == stage }
            assertEquals(contact.bottom, rule.bottom)
            val paymentCodes = children(page).filterIsInstance<ImageView>().filter {
                it.contentDescription in listOf(context.getString(R.string.donate_wechat), context.getString(R.string.donate_alipay)) }
            assertEquals(2, paymentCodes.size)
            for (image in paymentCodes) {
                assertNotNull(image.drawable)
                assertTrue(kotlin.math.abs(image.width - image.height) <= 1)
            }
            click(contact); capture("contact")
            assertEquals(3, children(page).filterIsInstance<ImageView>().count { it.contentDescription != null && it.drawable != null })
            page.back(); layout(page, w, h); click(button(page, "feedback")); capture("feedback")
        }
    }

    @Test fun appreciationCardZoomAndPhoneShowTheCompleteScanFieldFromThePoster() {
        val poster = context.resources.openRawResource(codes.wechatPay).use { BitmapFactory.decodeStream(it) }
        assertEquals(1152, poster.width)
        assertEquals(1152, poster.height)
        val expected = Bitmap.createBitmap(poster, 318, 183, 516, 516)
        val page = open()
        fun assertDisplayedMark() {
            layout(page)
            val image = children(page).filterIsInstance<ImageView>().single {
                it.contentDescription == context.getString(R.string.donate_wechat)
            }
            assertTrue(expected.sameAs((image.drawable as BitmapDrawable).bitmap))
        }
        assertDisplayedMark()
        click(button(page, "code-" + codes.wechatPay))
        assertDisplayedMark()
        page.back()
        layout(page)
        assertEquals("code-" + codes.wechatPay, page.findFocus().tag)

        val png = requireNotNull(WeChatAppreciation.markPng(context.resources, codes.wechatPay))
        assertTrue(expected.sameAs(BitmapFactory.decodeByteArray(png, 0, png.size)))
    }
}
