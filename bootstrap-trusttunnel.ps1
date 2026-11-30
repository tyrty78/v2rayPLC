# Windows port of TrustTunnelClient/scripts/bootstrap_conan_deps.py:
# exports AdGuard custom Conan recipes (dns-libs, native_libs_common) into the
# local Conan cache. export_conan.sh runs through Git-bash.
$root = $PSScriptRoot
$deps = 'F:\tt-deps'
$bash = 'C:\Program Files\Git\bin\bash.exe'
$env:CONAN_HOME = 'F:\Conan2'
$env:PATH = "F:\Python313;F:\Python313\Scripts;C:\Program Files\Git\bin;$env:PATH"

function Revision-For([string]$version) {
    if ($version -match '-g([0-9a-f]+)$') { return $Matches[1] }
    return "v$version"
}

function Nlc-Versions([string]$conanfile) {
    $list = @()
    foreach ($line in (Get-Content $conanfile)) {
        $t = $line.Trim()
        if ($t.StartsWith('self.requires("native_libs_common/') -and $t.Contains('@adguard/oss"')) {
            $list += $t.Split('@')[0].Split('/')[1]
        }
    }
    return $list
}

function Export-Conan([string]$dir, [string]$version) {
    & 'C:\Program Files\Git\cmd\git.exe' -C $dir checkout (Revision-For $version)
    if ($LASTEXITCODE -ne 0) { exit 1 }
    Push-Location $dir
    & $bash './scripts/export_conan.sh'
    $code = $LASTEXITCODE
    Pop-Location
    if ($code -ne 0) { exit 1 }
}

# Versions pinned by TrustTunnelClient/conanfile.py (and DnsLibs at 8be3dd64).
$nlcVersions = @('8.2.2')

$dnsDir = "$deps\dns-libs"
if (Test-Path $dnsDir) { Remove-Item $dnsDir -Recurse -Force }
& 'C:\Program Files\Git\cmd\git.exe' clone https://github.com/AdguardTeam/DnsLibs.git $dnsDir
if ($LASTEXITCODE -ne 0) { exit 1 }
$dnsLine =(Get-Content "$root\TrustTunnelClient\conanfile.py") | Where-Object { $_.Trim().StartsWith('self.requires("dns-libs/') }
$dnsVersion = $dnsLine.Trim().Split('@')[0].Split('/')[1]
& 'C:\Program Files\Git\cmd\git.exe' -C $dnsDir checkout (Revision-For $dnsVersion)
if ($LASTEXITCODE -ne 0) { exit 1 }
Push-Location $dnsDir
& $bash './scripts/export_conan.sh'
$code = $LASTEXITCODE
Pop-Location
if ($code -ne 0) { exit 1 }

$nlcDir = "$deps\native-libs-common"
if (Test-Path $nlcDir) { Remove-Item $nlcDir -Recurse -Force }
& 'C:\Program Files\Git\cmd\git.exe' clone https://github.com/AdguardTeam/NativeLibsCommon.git $nlcDir
if ($LASTEXITCODE -ne 0) { exit 1 }
foreach ($v in ($nlcVersions | Select-Object -Unique)) {
    Export-Conan $nlcDir $v
}
Write-Host 'BOOTSTRAP OK'