# Builds the OpenFlux CLI (Go, pluggable-carrier tunnel) for Android ABIs and stages
# the executable into plugin-openflux. GOOS=android needs -checklinkname=0 (same flag
# the upstream magefile adds for android targets).
#
# CGO is REQUIRED on android: Android 11+ (API 30) SELinux denies untrusted_app
# netlink_route_socket (b/155595000), so Go's net.Interfaces() fails with
# "netlinkrib: permission denied" and pion (Telemost's WebRTC carrier) cannot build
# its ICE candidates. The clang target API level is 24 (getifaddrs exists in bionic
# since API 24; matches host minSdk). cgo also gives the binary libc's resolver, which
# is the only DNS path that works on Android.
# NDK lookup: OPENFLUX_NDK, then ANDROID_NDK_HOME, then newest under $ANDROID_HOME\ndk.
param([string[]]$Abis = @('arm64-v8a'))

# -File binds comma lists as one string; normalize.
$Abis = $Abis -split ',' | ForEach-Object { $_.Trim() } | Where-Object { $_ }
$root = $PSScriptRoot
$openflux = if ($env:OPENFLUX_REPO) { $env:OPENFLUX_REPO } else { Join-Path (Split-Path $root) 'OpenFlux' }
if (-not (Test-Path "$openflux\main.go")) { Write-Error "OpenFlux repo not found: $openflux"; exit 1 }

$ndk = $env:OPENFLUX_NDK
if (-not $ndk) { $ndk = $env:ANDROID_NDK_HOME }
if (-not $ndk -and $env:ANDROID_HOME) {
    $ndk = Get-ChildItem (Join-Path $env:ANDROID_HOME 'ndk') -Directory -ErrorAction SilentlyContinue |
        Sort-Object Name -Descending | Select-Object -First 1 -ExpandProperty FullName
}
$clang = if ($ndk) { Join-Path $ndk 'toolchains\llvm\prebuilt\windows-x86_64\bin\clang.exe' } else { $null }
if (-not $clang -or -not (Test-Path $clang)) { Write-Error "NDK clang not found (set OPENFLUX_NDK or ANDROID_HOME): $clang"; exit 1 }

$env:PATH = "C:\Program Files\Go\bin;$env:PATH"
$env:CGO_ENABLED = '1'
$env:GOOS = 'android'
$env:GOFLAGS = '-buildvcs=false'
# ABI -> GOARCH + NDK clang target triple (API 24).
$archMap = @{
    'arm64-v8a'   = @('arm64', 'aarch64-linux-android24')
    'armeabi-v7a' = @('arm', 'armv7a-linux-androideabi24')
    'x86_64'      = @('amd64', 'x86_64-linux-android24')
    'x86'         = @('386', 'i686-linux-android24')
}

foreach ($abi in $Abis) {
    $pair = $archMap[$abi]
    if (-not $pair) { Write-Error "unsupported ABI: $abi"; exit 1 }
    $env:GOARCH = $pair[0]
    $env:CC = "$clang --target=$($pair[1])"
    $dst = "$root\plugin-openflux\src\main\jniLibs\$abi"
    New-Item -ItemType Directory -Force -Path $dst | Out-Null
    Write-Host "=== building openflux android/$($pair[0]) (cgo, $($pair[1])) -> $dst\libopenflux.so ==="
    Push-Location $openflux
    go build -trimpath -ldflags '-s -w -checklinkname=0' -o "$dst\libopenflux.so" .
    $code = $LASTEXITCODE
    Pop-Location
    if ($code -ne 0) { exit 1 }
}
Write-Host 'done'
