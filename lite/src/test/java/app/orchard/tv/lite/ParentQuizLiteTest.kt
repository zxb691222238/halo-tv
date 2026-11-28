package app.orchard.tv.lite

import android.content.Context
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23])
class ParentQuizLiteTest {
    @Test fun actualLiteRoundReadsTheActiveHouseholdBankAndKeepsWorkingWhenSwitchedOff() {
        val app: Context = RuntimeEnvironment.getApplication()
        Kids.init(app)
        val rows = (1..5).joinToString(",") { """{"prompt":"家庭题$it","options":["甲","乙"],"answer":1}""" }
        val fields = mapOf("action" to "save", "revision" to "0", "enabled" to "1", "selected" to "0",
            "banks" to """[{"name":"我的题","questions":[$rows]}]""")
        assertEquals(1L,ParentQuizStore.manage(app,fields).getLong("revision"))
        val current = Kids.questions()
        assertEquals(5,current.size)
        assertTrue(current.all { it.prompt.startsWith("家庭题") && it.choices[it.answers.single()] == "乙" })
        ParentQuizStore.manage(app,fields + mapOf("revision" to "1","enabled" to "0"))
        assertTrue(Kids.questions().none { it.prompt.startsWith("家庭题") })
        assertTrue(current.all { it.prompt.startsWith("家庭题") })
    }
}
