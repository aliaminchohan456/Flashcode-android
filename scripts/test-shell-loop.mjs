const base = process.env.OPENCODE_TEST_URL ?? "http://127.0.0.1:14099"
const auth = "Basic " + Buffer.from("opencode:test-password").toString("base64")
const headers = { Authorization: auth, "Content-Type": "application/json" }
const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms))
const created = await fetch(`${base}/api/session`, { method: "POST", headers, body: JSON.stringify({ location: { directory: "/data/local/tmp/oc-workspace" } }) })
const session = (await created.json()).data
await fetch(`${base}/api/session/${session.id}/prompt`, { method: "POST", headers, body: JSON.stringify({ id: `msg_shell_${Date.now()}`, text: "Run pwd and read test.txt.", delivery: "steer" }) })
let messages = []
for (let attempt = 0; attempt < 40; attempt++) {
  await sleep(500)
  messages = (await (await fetch(`${base}/api/session/${session.id}/message`, { headers })).json()).data ?? []
  if (messages.some((message) => message.type === "idle")) break
}
const tool = messages.flatMap((message) => message.content ?? []).find((part) => part.type === "tool" && part.name === "shell")
const output = tool?.state?.content?.map((part) => part.text).join("\n") ?? tool?.state?.output ?? ""
const idle = messages.find((message) => message.type === "idle")
console.log(JSON.stringify({ sessionID: session.id, idle: idle?.outcome, toolStatus: tool?.state?.status, output }, null, 2))
if (idle?.outcome !== "succeeded" || tool?.state?.status !== "completed" || !output.includes("hello")) process.exit(1)
