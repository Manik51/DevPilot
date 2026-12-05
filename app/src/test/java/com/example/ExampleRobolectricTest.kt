package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.engine.agent.AgentOrchestrator
import com.example.engine.llm.UniversalLlmClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @Test
  fun `read string from context`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertEquals("DevPilot", appName)
  }

  @Test
  fun `parses standard, reasoning_content fallback, and SSE OpenAI payloads`() {
    val standard = """{"model":"gpt-4o-mini","choices":[{"message":{"content":"Hello DevPilot"}}],"usage":{"prompt_tokens":12,"completion_tokens":5}}"""
    val parsedStd = UniversalLlmClient.parseOpenAiContent(standard)
    assertEquals("Hello DevPilot", parsedStd.text)
    assertEquals(12, parsedStd.promptTokens)
    assertEquals(5, parsedStd.completionTokens)

    val reasoningOnly = """{"model":"deepseek-r1","choices":[{"message":{"content":null,"reasoning_content":"Thinking output"}}]}"""
    val parsedReasoning = UniversalLlmClient.parseOpenAiContent(reasoningOnly)
    assertEquals("Thinking output", parsedReasoning.text)

    val sse = "data: {\"model\":\"free-proxy\",\"choices\":[{\"delta\":{\"content\":\"Hi \"}}]}\n" +
      "data: {\"model\":\"free-proxy\",\"choices\":[{\"delta\":{\"content\":\"there\"}}]}\n" +
      "data: [DONE]"
    val parsedSse = UniversalLlmClient.parseOpenAiContent(sse)
    assertEquals("Hi there", parsedSse.text)
    assertEquals("free-proxy", parsedSse.actualModel)
  }

  @Test
  fun `parses file tags and repairs unescaped newlines inside tool_call JSON`() {
    val llmOutput = """
      <file path="index.html">
      <h1>Hello</h1>
      </file>
      <tool_call>{"name":"write_file","args":{"path":"app.js","content":"line1
      line2"}}</tool_call>
    """.trimIndent()

    val calls = AgentOrchestrator.parseToolCalls(llmOutput)
    assertEquals(2, calls.size)
    assertEquals("write_file", calls[0].name)
    assertEquals("index.html", calls[0].args.getString("path"))
    assertTrue(calls[0].args.getString("content").contains("<h1>Hello</h1>"))

    assertEquals("write_file", calls[1].name)
    assertEquals("app.js", calls[1].args.getString("path"))
    assertTrue(calls[1].args.getString("content").contains("line1\n"))
  }
}
