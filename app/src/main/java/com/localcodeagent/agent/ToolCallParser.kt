package com.localcodeagent.agent

import org.json.JSONObject

object ToolCallParser {
    private val xmlTagRegex = Regex("""<tool_call>\s*(\{[\s\S]*?\})\s*</tool_call>""")
    private val fencedJsonRegex = Regex("""```(?:json|tool_call)?\s*(\{\s*"name"\s*:[\s\S]*?\})\s*```""")

    fun parse(response: String): AgentToolCall? {
        val rawJson = xmlTagRegex.find(response)?.groupValues?.get(1)
            ?: fencedJsonRegex.find(response)?.groupValues?.get(1)
            ?: return null

        return runCatching {
            val obj = JSONObject(rawJson.trim())
            val name = obj.optString("name", "").trim()
            if (name.isEmpty()) return null
            val args = obj.optJSONObject("args") ?: JSONObject()
            AgentToolCall(name = name, args = args)
        }.getOrNull()
    }

    fun stripToolCall(response: String): String {
        return response
            .replace(xmlTagRegex, "")
            .replace(fencedJsonRegex, "")
            .trim()
    }
}
