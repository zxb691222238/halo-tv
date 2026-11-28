package app.orchard.tv.ui.home

import android.content.Context
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** The phone edits a revisioned snapshot. Only the chosen bank is read when a TV quiz starts. */
internal object ParentQuizStore {
    private const val MAX_BANKS = 6
    private const val MAX_QUESTIONS = 80
    // Includes form URL encoding, where a CJK character can occupy nine bytes.
    fun acceptsLength(length: String?): Boolean = length?.toLongOrNull()?.let { it in 1L..262144L } == true

    private fun prefs(context: Context) = context.getSharedPreferences("halo_parent_questions_v1", Context.MODE_PRIVATE)
    private fun error(reason: String) = JSONObject().put("error", reason)
    private fun text(value: Any?, limit: Int): String {
        require(value is String)
        return value.trim().also { s -> require(s.isNotEmpty() && s.length <= limit && s.none { it < ' ' || it == '\u007f' }) }
    }

    private fun bankQuestions(rows: JSONArray): List<QuizQuestion> {
        require(rows.length() <= MAX_QUESTIONS)
        val seen = HashSet<String>()
        return List(rows.length()) { index ->
            val row = rows.getJSONObject(index)
            val prompt = text(row.get("prompt"), 56)
            require(seen.add(prompt))
            val options = row.getJSONArray("options")
            require(options.length() in 2..4)
            val choices = List(options.length()) { text(options.get(it), 18) }
            require(choices.distinct().size == choices.size)
            val answer = row.get("answer")
            require(answer is Int && answer in choices.indices)
            QuizQuestion(prompt, choices, setOf(answer), difficulty = 1)
        }
    }

    private fun canonicalBanks(raw: JSONArray): JSONArray {
        require(raw.length() <= MAX_BANKS)
        val names = HashSet<String>()
        val banks = JSONArray()
        var total = 0
        for (i in 0 until raw.length()) {
            val bank = raw.getJSONObject(i)
            val name = text(bank.get("name"), 20)
            require(names.add(name))
            val entries = bankQuestions(bank.getJSONArray("questions"))
            total += entries.size
            require(total <= MAX_QUESTIONS)
            val questions = JSONArray()
            for (q in entries) questions.put(JSONObject().put("prompt", q.prompt)
                .put("options", JSONArray(q.choices)).put("answer", q.answers.single()))
            banks.put(JSONObject().put("name", name).put("questions", questions))
        }
        return banks
    }

    @Synchronized
    fun active(context: Context): List<QuizQuestion> {
        val p = prefs(context)
        if (!p.getBoolean("enabled", false)) return emptyList()
        return try {
            val bank = JSONArray(p.getString("banks", "[]")).getJSONObject(p.getInt("selected", 0))
            bankQuestions(bank.getJSONArray("questions"))
        } catch (_: JSONException) { emptyList() } catch (_: IllegalArgumentException) { emptyList() }
    }

    @Synchronized
    fun manage(context: Context, fields: Map<String, String>): JSONObject {
        val p = prefs(context)
        val revision = p.getLong("revision", 0)
        return try {
            when (fields["action"]) {
                "read" -> JSONObject().put("revision", revision).put("enabled", p.getBoolean("enabled", false))
                    .put("selected", p.getInt("selected", 0)).put("banks", JSONArray(p.getString("banks", "[]")))
                "save" -> {
                    if (fields["revision"]?.toLongOrNull() != revision) return error("conflict")
                    val raw = fields["banks"] ?: return error("invalid")
                    if (raw.length > 64000) return error("invalid")
                    val banks = canonicalBanks(JSONArray(raw))
                    val selected = fields["selected"]?.toIntOrNull() ?: return error("invalid")
                    require(if (banks.length() == 0) selected == 0 else selected in 0 until banks.length())
                    require(fields["enabled"] in listOf("0", "1"))
                    val enabled = fields["enabled"] == "1"
                    require(!enabled || (banks.optJSONObject(selected)?.getJSONArray("questions")?.length() ?: 0) > 0)
                    val saved = p.edit().putString("banks", banks.toString()).putInt("selected", selected)
                        .putBoolean("enabled", enabled).putLong("revision", revision + 1).commit()
                    if (saved) JSONObject().put("revision", revision + 1) else error("storage")
                }
                else -> error("invalid")
            }
        } catch (_: JSONException) { error("invalid") } catch (_: IllegalArgumentException) { error("invalid") }
    }
}
