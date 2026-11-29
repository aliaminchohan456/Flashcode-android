import { NodeRuntime } from "@effect/platform-node"
import { Effect } from "effect"
import { ServerProcess } from "./server-process"

const port = Number(process.env.OPENCODE_PORT ?? process.argv[2] ?? "4096")
if (!Number.isInteger(port) || port < 1 || port > 65535) throw new Error("Invalid OPENCODE_PORT")

process.env.OPENCODE_DISABLE_FFF ??= "1"
process.env.OPENCODE_DISABLE_FILEWATCHER ??= "1"
process.env.OPENCODE_DISABLE_AUTOUPDATE ??= "1"
process.env.NO_PROXY = "127.0.0.1,localhost,::1"
process.env.no_proxy = process.env.NO_PROXY

Effect.gen(function* () {
  yield* ServerProcess.run({ mode: "default", hostname: "127.0.0.1", port })
}).pipe(
  Effect.scoped,
  NodeRuntime.runMain({ disableErrorReporting: true }),
)
