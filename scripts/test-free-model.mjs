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
const sent = await fetch(`${base}/api/session/${session.id}/prompt`, {
  method: "POST",
  headers,
  body: JSON.stringify({
    id: `msg_free_${Date.now()}`,
    text: "Reply with exactly this token and nothing else: OPENCODE_FREE_OK",
    delivery: "steer",
  }),
})

let messages = []
for (let attempt = 0; attempt < 90; attempt++) {
  await sleep(1_000)
  const response = await fetch(`${base}/api/session/${session.id}/message`, { headers })
  messages = (await response.json()).data ?? []
  if (messages.some((message) => message.type === "idle")) break
}

const assistant = messages.findLast((message) => message.type === "assistant")
const text = assistant?.content?.find((part) => part.type === "text")?.text ?? ""
const idle = messages.find((message) => message.type === "idle")
const result = {
  sessionID: session.id,
  createStatus: created.status,
  sendStatus: sent.status,
  model: assistant?.model,
  idle: idle?.outcome,
  text,
  retry: assistant?.retry?.error,
}
console.log(JSON.stringify(result, null, 2))
if (idle?.outcome !== "succeeded" || !text.includes("OPENCODE_FREE_OK")) process.exit(1)
