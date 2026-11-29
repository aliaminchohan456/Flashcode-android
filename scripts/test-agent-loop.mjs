const base = process.env.OPENCODE_TEST_URL ?? "http://127.0.0.1:14099"
const auth = "Basic " + Buffer.from("opencode:test-password").toString("base64")
const headers = { Authorization: auth, "Content-Type": "application/json" }
const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms))

const created = await fetch(`${base}/api/session`, {
  method: "POST",
  headers,
  body: JSON.stringify({ location: { directory: "/data/local/tmp/oc-workspace" } }),
})
const session = (await created.json()).data
const messageID = `msg_fixture_${Date.now()}`
const sent = await fetch(`${base}/api/session/${session.id}/prompt`, {
  method: "POST",
  headers,
  body: JSON.stringify({ id: messageID, text: "Read test.txt and report its exact contents.", delivery: "steer" }),
})

let messages = []
for (let attempt = 0; attempt < 40; attempt++) {
  await sleep(500)
  const response = await fetch(`${base}/api/session/${session.id}/message`, { headers })
  const payload = await response.json()
  messages = payload.data ?? []
  if (messages.some((message) => message.type === "idle")) break
}

const tool = messages.flatMap((message) => message.content ?? []).find((part) => part.type === "tool" && part.name === "read")
const assistant = messages.findLast((message) => message.type === "assistant" && message.content?.some((part) => part.type === "text"))
const result = {
  sessionID: session.id,
  createStatus: created.status,
  sendStatus: sent.status,
  idle: messages.some((message) => message.type === "idle" && message.outcome === "succeeded"),
  toolStatus: tool?.state?.status,
  toolOutput: tool?.state?.content?.map((part) => part.text).join("\n"),
  assistantText: assistant?.content?.find((part) => part.type === "text")?.text,
}
console.log(JSON.stringify(result, null, 2))
if (!result.idle || result.toolStatus !== "completed" || !String(result.toolOutput).includes("hello")) process.exit(1)
