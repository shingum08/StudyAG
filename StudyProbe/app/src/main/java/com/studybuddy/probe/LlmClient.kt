package com.studybuddy.probe

import org.json.JSONArray

/** Claude와 Gemini를 같은 방식으로 부르기 위한 공통 모양. content는 Claude 형식(text / image 블록) 배열. */
interface LlmClient {
    fun stream(
        model: String,
        system: String,
        userContent: JSONArray,
        maxTokens: Int,
        webSearch: Boolean = false,
        onText: (String) -> Unit = {},
    ): Pair<String, ClaudeClient.Usage>
}
