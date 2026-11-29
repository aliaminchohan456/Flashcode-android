param(
    [string]$Commit = "6f46fd53cf5d874f5f97e62ad5319a5c502693f7",
    [string]$Version = "2.4.1-android"
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$source = Join-Path $root ".runtime-build/opencode"
$artifacts = Join-Path $root ".runtime-build"

New-Item -ItemType Directory -Force $artifacts | Out-Null
if (-not (Test-Path (Join-Path $source ".git"))) {
    git clone https://github.com/anomalyco/opencode.git $source
}
git -C $source fetch --depth 1 origin $Commit
git -C $source checkout --detach $Commit
git -C $source clean -ffdx

Push-Location $source
try {
    bun install --ignore-scripts --frozen-lockfile
    Copy-Item (Join-Path $root "scripts/runtime/android-server.ts") "packages/cli/src/android-server.ts" -Force
    Copy-Item (Join-Path $root "scripts/runtime/build-android.ts") "packages/cli/script/build-android.ts" -Force
    if (Test-Path "packages/cli/bunfig.toml") {
        Rename-Item "packages/cli/bunfig.toml" "bunfig.toml.disabled" -Force
    }
    $http = "node_modules/.bun/@effect+platform-node@4.1.0+cdfe17b7ee0d326d/node_modules/@effect/platform-node/dist/internal/http.js"
    $body = Get-Content $http -Raw
    $body = $body.Replace(
        'createRequire(typeof __filename === "string" ? __filename : import.meta.url)',
        'createRequire("/opencode-android-server.js")'
    )
    Set-Content $http $body -NoNewline

    $env:OPENCODE_VERSION = $Version
    $env:OPENCODE_ANDROID_TARGET = "bun-linux-x64-android"
    bun packages/cli/script/build-android.ts
    $env:OPENCODE_ANDROID_TARGET = "bun-linux-aarch64-android"
    bun packages/cli/script/build-android.ts
}
finally {
    Pop-Location
}

$targets = @(
    @{ ABI = "x86_64"; Source = "opencode-android-x64" },
    @{ ABI = "arm64-v8a"; Source = "opencode-android-arm64" }
)
$artifactsManifest = @()
foreach ($target in $targets) {
    $directory = Join-Path $root "server/src/main/jniLibs/$($target.ABI)"
    New-Item -ItemType Directory -Force $directory | Out-Null
    $sourceBinary = Join-Path $artifacts $target.Source
    $targetBinary = Join-Path $directory "libopencode_server.so"
    Copy-Item $sourceBinary $targetBinary -Force
    $hash = Get-FileHash $targetBinary -Algorithm SHA256
    $length = (Get-Item $targetBinary).Length
    Write-Output "$($target.ABI) $($hash.Hash.ToLowerInvariant()) $length"
    $artifactsManifest += @{
        abi = $target.ABI
        file = "libopencode_server.so"
        sha256 = $hash.Hash.ToLowerInvariant()
        size = $length
    }
}
$manifest = @{
    schemaVersion = 1
    version = $Version
    opencodeCommit = $Commit
    bunVersion = "1.4.5"
    artifacts = @($artifactsManifest)
}
$manifestDirectory = Join-Path $root "server/src/main/assets"
New-Item -ItemType Directory -Force $manifestDirectory | Out-Null
[System.IO.File]::WriteAllText((Join-Path $manifestDirectory "opencode-runtime.json"), ($manifest | ConvertTo-Json -Depth 4), (New-Object System.Text.UTF8Encoding($false)))

