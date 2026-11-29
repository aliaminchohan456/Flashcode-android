import http from "node:http"
import fs from "node:fs"
import path from "node:path"
import { fileURLToPath } from "node:url"

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..")
const log = path.join(root, ".runtime-build/mock-requests.jsonl")
const toolName = process.argv[2] ?? process.env.MOCK_TOOL ?? "read"
const delayMs = Math.max(0, Number(process.argv[3] ?? process.env.MOCK_DELAY_MS ?? 0))
const finalText = process.env.MOCK_FINAL_TEXT ?? "Fixture complete: the tool returned the workspace file."
const reasoningText = process.env.MOCK_REASONING === "1" ? "QA thought: inspect the request before choosing the tool." : null
const toolArguments = toolName === "shell"
  ? { command: "pwd && cat test.txt", workdir: "/data/local/tmp/oc-workspace" }
  : toolName === "shell-outside" || toolName === "bash"
    ? { command: "cat /sdcard/Download/opencode-shared-test.txt" }
    : toolName === "write"
      ? { path: "qa-created.txt", content: "created by OpenCode Android QA\n" }
      : { path: "test.txt" }
fs.mkdirSync(path.dirname(log), { recursive: true })

const server = http.createServer((request, response) => {
  if (request.method === "GET" && request.url === "/v1/models") {
    json(response, { object: "list", data: [{ id: "mock-model", object: "model", created: 0, owned_by: "fixture" }] })
    return
  }
  if (request.method !== "POST" || request.url !== "/v1/chat/completions") {
    json(response, { error: { message: "Not found" } }, 404)
    return
  }
  let body = ""
  request.on("data", (chunk) => (body += chunk))
  request.on("end", async () => {
    const input = JSON.parse(body)
    fs.appendFileSync(log, JSON.stringify({ at: new Date().toISOString(), input }) + "\n")
    if (delayMs) await new Promise((resolve) => setTimeout(resolve, delayMs))
    const hasToolResult = Array.isArray(input.messages) && input.messages.some((message) => message.role === "tool")
    response.writeHead(200, {
      "Content-Type": "text/event-stream",
      "Cache-Control": "no-cache",
      Connection: "keep-alive",
    })
    if (!hasToolResult) {
      chunk(response, {
        id: "chatcmpl-fixture-tool",
        object: "chat.completion.chunk",
        created: Math.floor(Date.now() / 1000),
        model: "mock-model",
        choices: [{
          index: 0,
          delta: {
            role: "assistant",
            content: null,
            ...(reasoningText ? { reasoning_content: reasoningText } : {}),
            tool_calls: [{
              index: 0,
              id: "call_fixture_read",
              type: "function",
              function: { name: toolName, arguments: JSON.stringify(toolArguments) },
            }],
          },
          finish_reason: null,
        }],
      })
      chunk(response, {
        id: "chatcmpl-fixture-tool",
        object: "chat.completion.chunk",
        created: Math.floor(Date.now() / 1000),
        model: "mock-model",
        choices: [{ index: 0, delta: {}, finish_reason: "tool_calls" }],
      })
    } else {
      chunk(response, {
        id: "chatcmpl-fixture-final",
        object: "chat.completion.chunk",
        created: Math.floor(Date.now() / 1000),
        model: "mock-model",
        choices: [{ index: 0, delta: { role: "assistant", content: finalText, ...(reasoningText ? { reasoning_content: "QA thought: the tool result is ready." } : {}) }, finish_reason: null }],
      })
      chunk(response, {
        id: "chatcmpl-fixture-final",
        object: "chat.completion.chunk",
        created: Math.floor(Date.now() / 1000),
        model: "mock-model",
        choices: [{ index: 0, delta: {}, finish_reason: "stop" }],
      })
    }
    response.write("data: [DONE]\n\n")
    response.end()
  })
})

function json(response, value, status = 200) {
  response.writeHead(status, { "Content-Type": "application/json" })
  response.end(JSON.stringify(value))
}

function chunk(response, value) {
  response.write(`data: ${JSON.stringify(value)}\n\n`)
}

server.listen(4010, "0.0.0.0", () => console.log(`mock-llm listening on 4010 tool=${toolName} delayMs=${delayMs}`))
