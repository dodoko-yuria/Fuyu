package dev.sakura.app.data

import org.json.JSONArray
import org.json.JSONObject

/** Only complete JSON values that satisfy the repository schema can be recovered. */
internal object JsonRecovery {
    /** Positions contain tuples, not sets. Never merge individual coordinates or timestamps. */
    fun mergeFor(component: String, recovered: Any, current: Any): Any {
        if (component != "positions.json") return merge(recovered, current)
        require(recovered is JSONObject && current is JSONObject)
        return JSONObject(recovered.toString()).apply {
            for (key in current.keys()) put(key, current.getJSONArray(key))
        }
    }
    fun recover(name: String, text: String): Any {
        runCatching { BackupValidation.json(name, text) }.getOrNull()?.let { return it }
        val stack = ArrayList<Char>()
        val cuts = ArrayDeque<Pair<Int, String>>()
        var quoted = false
        var escaped = false
        for (index in text.indices) {
            val char = text[index]
            if (quoted) {
                if (escaped) escaped = false
                else if (char == '\\') escaped = true
                else if (char == '"') quoted = false
                continue
            }
            when (char) {
                '"' -> quoted = true
                '{' -> stack.add('}')
                '[' -> stack.add(']')
                '}', ']' -> if (stack.lastOrNull() == char) stack.removeAt(stack.lastIndex) else break
                ',' -> if (stack.isNotEmpty()) {
                    cuts.addLast(index to stack.asReversed().joinToString(""))
                    if (cuts.size > 64) cuts.removeFirst()
                }
            }
        }
        for ((end, closing) in cuts.reversed()) {
            val candidate = runCatching { BackupValidation.json(name, text.substring(0, end) + closing) }.getOrNull()
            if (candidate is JSONArray && candidate.length() > 0) return candidate
            if (candidate is JSONObject && candidate.length() > 0) return candidate
        }
        error("No complete recoverable records")
    }

    /** Newer live values take priority. Collections retain recovered records absent from the live snapshot. */
    fun merge(recovered: Any, current: Any): Any = when {
        recovered is JSONObject && current is JSONObject -> JSONObject(recovered.toString()).apply {
            for (key in current.keys()) {
                put(key, if (has(key)) merge(get(key), current.get(key)) else current.get(key))
            }
        }
        recovered is JSONArray && current is JSONArray -> {
            val seen = hashSetOf<String>()
            JSONArray().apply {
                for (array in listOf(current, recovered)) for (i in 0 until array.length()) {
                    val value = array.get(i)
                    if (seen.add(identity(value))) put(value)
                }
            }
        }
        else -> current
    }

    private fun identity(value: Any): String {
        if (value !is JSONObject) return value.toString()
        val fields = when {
            value.has("pluginId") -> listOf("pluginId", "path")
            value.has("pid") -> listOf("pid", "path")
            value.has("key") -> listOf("key", "translated")
            value.has("i") -> listOf("i")
            value.has("p") && value.has("t") -> listOf("p", "n", "t")
            else -> return value.toString()
        }
        return JSONArray(fields.map { value.opt(it) }).toString()
    }
}
