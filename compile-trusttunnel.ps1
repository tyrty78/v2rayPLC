# Builds the TrustTunnel CLI (SOCKS-capable) for Android ABIs from the pristine
# TrustTunnelClient submodule and stages the executables into the plugin project.
# Mirrors compile-hevtun.sh: toolchain lives on F:, submodule sources untouched.
param([string[]]$Abis = @('arm64-v8a', 'armeabi-v7a', 'x86_64', 'x86'))

# -File binds comma lists as one string; normalize.
$Abis = $Abis -split ',' | ForEach-Object { $_.Trim() } | Where-Object { $_ }
$root = $PSScriptRoot
$env:ANDROID_HOME = 'F:\AndroidSdk'
$env:RUSTUP_HOME = 'F:\Rustup'
$env:CARGO_HOME = 'F:\Cargo'
$env:RUSTUP_TOOLCHAIN = '1.95-x86_64-pc-windows-gnu'
$env:CONAN_HOME = 'F:\Conan2'
$env:PATH = "F:\CMake\cmake-3.31.6-windows-x86_64\bin;F:\Ninja;F:\Python313;F:\Python313\Scripts;F:\Cargo\bin;F:\WinLibs\mingw64\bin;C:\Program Files\Go\bin;C:\Program Files\Git\bin;$env:PATH"

$ndk = 'F:\AndroidSdk\ndk\30.0.16248370'

conan profile detect --force
if ($LASTEXITCODE -ne 0) { exit 1 }

foreach ($abi in $Abis) {
    $b = "F:\tt-build\$abi"
    Write-Host "=== configure $abi ==="
    cmake -S "$root\plugin-trusttunnel\native" -B $b -G Ninja `
        "-DCMAKE_TOOLCHAIN_FILE=$ndk\build\cmake\android.toolchain.cmake" `
        "-DANDROID_ABI=$abi" "-DANDROID_PLATFORM=android-26" "-DANDROID_STL=c++_static" `
        "-DCMAKE_BUILD_TYPE=RelWithDebInfo"
    if ($LASTEXITCODE -ne 0) { exit 1 }
    Write-Host "=== build $abi ==="
    cmake --build $b --target tt_socks
    if ($LASTEXITCODE -ne 0) { exit 1 }
    $dst = "$root\plugin-trusttunnel\src\main\jniLibs\$abi"
    New-Item -ItemType Directory -Force -Path $dst | Out-Null
    # Keep the unstripped RelWithDebInfo binary for symbolication, ship a stripped
    # copy: ~80 MB of debug info per ABI OOMs AGP's packageDebug at the default heap.
    $sym = "F:\tt-symbols\$abi"
    New-Item -ItemType Directory -Force -Path $sym | Out-Null
    Copy-Item "$b\tt_socks" "$sym\libttclient.so" -Force
    Copy-Item "$b\tt_socks" "$dst\libttclient.so" -Force
    & "$ndk\toolchains\llvm\prebuilt\windows-x86_64\bin\llvm-strip.exe" --strip-unneeded "$dst\libttclient.so"
    if ($LASTEXITCODE -ne 0) { exit 1 }
    Write-Host "OK $abi -> $dst\libttclient.so (symbols: $sym)"
}