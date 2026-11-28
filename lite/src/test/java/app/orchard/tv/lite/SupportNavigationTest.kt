package app.orchard.tv.lite

import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23, 28], qualifiers = "zh-rCN-w960dp-h540dp-land-mdpi")
class SupportNavigationTest {
    private val app = RuntimeEnvironment.getApplication()
    private fun tree(view: View): List<View> = listOf(view) + if (view is ViewGroup)
        (0 until view.childCount).flatMap { tree(view.getChildAt(it)) } else emptyList()
    private fun layout(view: View) {
        view.measure(View.MeasureSpec.makeMeasureSpec(960, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(540, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, 960, 540)
    }

    @Test fun mainPanelHasFullWidthSupportAndAboutBesideUpdateWithNoNoticeAction() {
        Ui.init(app); LiteSettings.init(app); Kids.init(app)
        Kids.leave()
        var support = 0; var about = 0
        val shortcuts = mutableListOf<DesktopShortcut>()
        val center = ControlCenter(app, {}, CcPage.Main, open = {}, locked = { it() }, personalize = {},
            wallpaper = {}, screensaver = {}, showSupport = { support++ }, showNotice = { about++ },
            colorChanged = {}, goTo = {}, bootLabel = null, clearBoot = {}, shortcut = { shortcuts.add(it) }, noInputs = {})
        layout(center)
        val rows = tree(center).filterIsInstance<MenuRow>()
        fun findRow(vararg labels: Int): MenuRow {
            val names = labels.map { app.getString(it) }
            return checkNotNull(rows.singleOrNull { it.text in names }) {
                "Expected one of $names in ${rows.map { it.text }}"
            }
        }
        val kids = findRow(R.string.halo_kids_mode)
        val elders = findRow(R.string.halo_elders_mode)
        val shuffle = findRow(R.string.lite_shuffle_wallpaper)
        val color = findRow(R.string.halo_desktop_text_color)
        assertSame(kids.parent, elders.parent)
        assertSame(kids.parent, shuffle.parent)
        assertTrue(kids.left < elders.left && elders.left < shuffle.left)
        assertTrue((kids.parent as View).bottom <= color.top)
        shuffle.click()
        assertEquals(listOf(DesktopShortcut.Wallpaper), shortcuts)
        val entry = findRow(R.string.support_entry)
        assertEquals("打赏｜联系作者·问题反馈·功能建议", entry.text)
        // Reserve the icon, chevron, spacing and both insets used by MenuRow.
        val textRoom = entry.width - Ui.px(70f) - Ui.text(13f, 500).measureText("›")
        assertTrue(Ui.text(14f, 500).measureText(entry.text) <= textRoom)
        val update = findRow(R.string.lite_update, R.string.lite_online_new)
        val info = findRow(R.string.halo_notice_title)
        assertTrue(entry.width > update.width * 1.9)
        assertSame(update.parent, info.parent)
        assertTrue(info.left > update.left)
        assertFalse(rows.any { it.text.contains("公告") })
        entry.click(); info.click()
        assertEquals(1, support); assertEquals(1, about)
    }

    @Test fun sheetBackClosesOneLevelAndBranchesReuseTheTvResources() {
        Ui.init(app)
        var exits = 0
        var unlock: (() -> Unit)? = null
        val sheet = SupportSheet(app, { exits++ }, { unlock = it })
        layout(sheet)
        fun back() {
            sheet.onKey(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK))
            sheet.onKey(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK))
            layout(sheet)
        }
        fun action(tag: String) = sheet.findViewWithTag<View>(tag)!!
        assertNotNull(action("code-" + R.raw.donate_wechat))
        assertNotNull(action("code-" + R.drawable.donate_alipay))
        action("contact").performClick(); layout(sheet)
        action("code-" + R.drawable.lite_contact_wechat).performClick(); layout(sheet)
        assertNotNull(action("zoom-back"))
        back(); assertEquals("code-" + R.drawable.lite_contact_wechat, sheet.findFocus().tag)
        back(); assertEquals("contact", sheet.findFocus().tag)
        action("feedback").performClick(); layout(sheet)
        assertNotNull(unlock)
        assertTrue(tree(sheet).filterIsInstance<TextView>().any { it.text == app.getString(R.string.support_title) })
        unlock!!.invoke(); layout(sheet)
        assertNotNull(action("return"))
        back(); assertEquals("feedback", sheet.findFocus().tag)
        assertEquals(0, exits)
        back(); assertEquals(1, exits)
    }
}
