package app.orchard.tv.ui.home

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23])
class ParentQuizStoreTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private fun row(title: String, answer: Any = 1) = JSONObject().put("prompt", title)
        .put("options", JSONArray(listOf("否", "是", "其他"))).put("answer", answer)
    private fun bank(name: String, vararg rows: JSONObject) = JSONObject().put("name", name).put("questions", JSONArray(rows.toList()))
    private fun read() = ParentQuizStore.manage(context, mapOf("action" to "read"))
    private fun save(banks: JSONArray, revision: Long = 0, selected: Int = 0, enabled: Boolean = true) =
        ParentQuizStore.manage(context, mapOf("action" to "save", "banks" to banks.toString(), "revision" to revision.toString(),
            "selected" to selected.toString(), "enabled" to if (enabled) "1" else "0"))
    private fun round() = QuizBank.round(emptySet(), Random(42), parentQuestions = ParentQuizStore.active(context))

    @Test fun disabledByDefaultAndBankChangesOnlyAffectTheNextRound() {
        assertFalse(read().getBoolean("enabled"))
        val first = bank("姐姐", *Array(6) { row("姐姐的题$it") })
        val second = bank("弟弟", row("弟弟的第一题"))
        val banks = JSONArray(listOf(first, second))
        assertEquals(1L, save(banks).getLong("revision"))
        val initial = round()
        assertEquals(5, initial.map { it.prompt }.distinct().size)
        assertTrue(initial.all { it.prompt.startsWith("姐姐") && it.choices[it.answers.single()] == "是" })
        val remaining = QuizBank.round(initial.map { it.prompt }.toSet(), Random(1), parentQuestions = ParentQuizStore.active(context))
        assertEquals(1, remaining.count { q -> initial.none { it.prompt == q.prompt } })
        save(banks, 1, 1)
        assertEquals(listOf("弟弟的第一题"), ParentQuizStore.active(context).map { it.prompt })
        assertEquals(1, round().count { it.prompt.startsWith("弟弟") })
        assertTrue(initial.none { it.prompt.startsWith("弟弟") })
        save(banks, 2, 1, false)
        assertTrue(ParentQuizStore.active(context).isEmpty())
        assertEquals(2, read().getJSONArray("banks").length())
        assertEquals(QuizBank.round(emptySet(), Random(42)), round())
    }

    @Test fun invalidImportDoesNotReplaceAnyValidQuestionsAndStalePhonesCannotOverwrite() {
        val original = bank("家长", row("第一题"))
        val banks = JSONArray(listOf(original))
        assertEquals(1L, save(banks).getLong("revision"))
        for (bad in listOf(
            bank("题库", row("")), bank("题库", row("a", -1)), bank("题库", row("a", 1.5)), bank("题库", row("a", "1")),
            bank("题库", row("a"), row("a")), bank("题库", row("bad\nline")), bank("题库", row("长".repeat(57))),
            bank("题库", row("a").put("options", JSONArray(listOf("是", "是")))),
            bank("题库", row("a").put("options", JSONArray(listOf("是")))),
            bank("题库", row("a").put("options", JSONArray(listOf("是".repeat(19), "否")))),
            bank("题库", row("a").put("options", JSONArray(listOf("a","b","c","d","e")))),
            bank("题库", *Array(81) { row("Q$it") })
        )) assertEquals("invalid", save(JSONArray(listOf(original,bad)),1).getString("error"))
        assertEquals("invalid", save(JSONArray(listOf(original,original)),1).getString("error"))
        assertEquals("invalid", save(JSONArray((0..6).map { bank("套$it",row("a")) }),1).getString("error"))
        assertEquals("invalid", save(JSONArray(listOf(bank("空"))),1).getString("error"))
        assertEquals("invalid", save(banks,1,3).getString("error"))
        assertEquals("conflict", save(JSONArray(),0,enabled=false).getString("error"))
        assertEquals(1L, read().getLong("revision"))
        assertEquals("第一题",ParentQuizStore.active(context).single().prompt)
        assertTrue(ParentQuizStore.acceptsLength("262144"))
        for (v in listOf(null, "", "0","-10","262145","NaN")) assertFalse(ParentQuizStore.acceptsLength(v))
    }

    @Test fun twoPhonesSavingSameRevisionAllowOneCompleteWrite() {
        val start = java.util.concurrent.CountDownLatch(1)
        val pool = java.util.concurrent.Executors.newFixedThreadPool(2)
        try {
            val attempts = listOf("孩子甲","孩子乙").map { name -> pool.submit<JSONObject> {
                start.await(); save(JSONArray(listOf(bank(name, row(name)))))
            } }
            start.countDown()
            val result = attempts.map { it.get(5, java.util.concurrent.TimeUnit.SECONDS) }
            assertEquals(1,result.count { it.optLong("revision") == 1L })
            assertEquals(1,result.count { it.optString("error") == "conflict" })
            assertEquals(1,read().getJSONArray("banks").length())
        } finally { pool.shutdownNow() }
    }

    @Test fun seededSupplementRespectsStageSubjectAndOverlappingQuestions() {
        val builtin = QuizBank.round(emptySet(),Random(4),stage=2,subject=1).first()
        val relative = QuizQuestion(builtin.prompt,listOf("自己的","其他"),setOf(0),1)
        val own = listOf(relative, QuizQuestion("家庭题", listOf("是","否"),setOf(1),1))
        repeat(40) { n ->
            val result = QuizBank.round(emptySet(),Random(n),stage=2,subject=1,parentQuestions=own)
            assertEquals(5,result.map { it.prompt }.distinct().size)
            assertEquals(2,result.count { q -> own.any { it.prompt==q.prompt } })
            assertEquals("自己的",result.single { it.prompt==relative.prompt }.let { it.choices[it.answers.single()] })
            assertTrue(result.filter { q -> own.none { it.prompt==q.prompt } }.all { it.subject==1 && it.stage in listOf(0,2) })
        }
    }
}
