import path from "node:path"

const root = path.resolve(import.meta.dirname, "../../..")
const target = (process.env.OPENCODE_ANDROID_TARGET ?? "bun-linux-x64-android") as Bun.Build.CompileTarget
const arch = target.includes("aarch64") ? "arm64" : "x64"
const outfile = path.resolve(root, `../opencode-android-${arch}`)

const emptyAssets = {
  name: "empty-opencode-assets",
  setup(build: Bun.Builder) {
    build.onResolve({ filter: /^virtual:opencode-app-assets$/ }, () => ({ path: "empty", namespace: "opencode-empty" }))
    build.onLoad({ filter: /^empty$/, namespace: "opencode-empty" }, () => ({
      loader: "js",
      contents: "export default () => new Uint8Array([4,2,0,0,123,125])",
    }))
    build.onResolve({ filter: /^@parcel\/watcher\/wrapper\.js$/ }, () => ({ path: "watcher", namespace: "opencode-stub" }))
    build.onLoad({ filter: /^watcher$/, namespace: "opencode-stub" }, () => ({
      loader: "js",
      contents: "export const createWrapper = () => { throw new Error('Parcel watcher is unavailable on Android') }",
    }))
    build.onResolve({ filter: /^@opencode\/pty$/ }, () => ({ path: "pty", namespace: "opencode-stub" }))
    build.onLoad({ filter: /^pty$/, namespace: "opencode-stub" }, () => ({
      loader: "js",
      contents: "export const binaryPath = undefined",
    }))
    build.onResolve({ filter: /^@ff-labs\/fff-bun$/ }, () => ({ path: "fff", namespace: "opencode-stub" }))
    build.onLoad({ filter: /^fff$/, namespace: "opencode-stub" }, () => ({
      loader: "js",
      contents: "export class FileFinder { static isAvailable() { return false }; static create() { return { ok: false, error: 'FFF is unavailable on Android' } } }",
    }))
    build.onResolve({ filter: /^bun-pty$/ }, () => ({ path: "bunpty", namespace: "opencode-stub" }))
    build.onLoad({ filter: /^bunpty$/, namespace: "opencode-stub" }, () => ({
      loader: "js",
      contents: "export const spawn = () => { throw new Error('PTY is unavailable in the Android server build') }",
    }))
    build.onLoad({ filter: /platform-node-shared[/\\]dist[/\\]NodeWS\.js$/ }, () => ({
      loader: "js",
      contents: "export { createWebSocketStream, extension, Receiver, Sender, subprotocol, WebSocket, WebSocketServer } from 'ws'",
    }))
  },
}

const result = await Bun.build({
  entrypoints: [path.resolve(import.meta.dirname, "../src/android-server.ts")],
  tsconfig: path.resolve(import.meta.dirname, "../tsconfig.json"),
  outdir: path.dirname(outfile),
  naming: path.basename(outfile) + ".js",
  target: "bun",
  format: "esm",
  minify: false,
  bytecode: false,
  sourcemap: "none",
  external: [
    "@opencode/pty",
    "@opencode/pty/*",
    "@parcel/watcher",
    "@ff-labs/fff-bun",
    "@ff-labs/fff-node",
    "@number0/iroh-*",
  ],
  plugins: [emptyAssets],
  define: {
    OPENCODE_VERSION: JSON.stringify(process.env.OPENCODE_VERSION ?? "2.4.1-android"),
    OPENCODE_CHANNEL: JSON.stringify("android"),
    OPENCODE_ARTIFACT: JSON.stringify("android"),
    OPENCODE_RELEASE_HIGHLIGHTS: JSON.stringify("[]"),
  },
})

if (!result.success) {
  for (const log of result.logs) console.error(log)
  process.exit(1)
}

const compiled = await Bun.build({
  entrypoints: [path.join(path.dirname(outfile), path.basename(outfile) + ".js")],
  outdir: path.dirname(outfile),
  naming: path.basename(outfile),
  target: "bun",
  format: "esm",
  minify: false,
  external: [
    "@opencode/pty",
    "@opencode/pty/*",
    "@parcel/watcher",
    "@ff-labs/fff-bun",
    "@ff-labs/fff-node",
    "@number0/iroh-*",
  ],
  compile: {
    target,
    outfile,
    autoloadBunfig: false,
    autoloadDotenv: false,
    autoloadPackageJson: false,
    execArgv: ["--smol", "--no-warnings"],
  },
})

if (!compiled.success) {
  for (const log of compiled.logs) console.error(log)
  process.exit(1)
}

console.log(`Built ${outfile} for ${target}`)
