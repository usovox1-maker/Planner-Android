# Run locally in PowerShell, never in a shared/public terminal.
$ErrorActionPreference = 'Stop'
$repo = 'usovox1-maker/Planner-Android'
$alias = 'planner-android'
$folder = Join-Path $HOME 'Planner-Android-signing'
$key = Join-Path $folder 'planner-android.p12'
$gh = (Get-Command gh -ErrorAction Stop).Source
$keytool = (Get-Command keytool -ErrorAction Stop).Source
& $gh auth status
if ($LASTEXITCODE -ne 0) {
    & $gh auth login --hostname github.com --web
    if ($LASTEXITCODE -ne 0) { throw 'GitHub login failed.' }
}
& $gh repo view $repo --json nameWithOwner --jq '.nameWithOwner'
if ($LASTEXITCODE -ne 0) { throw 'Cannot access the new repository.' }
$releases = & $gh release list -R $repo --limit 1
if ($LASTEXITCODE -ne 0) { throw 'Cannot check releases.' }
if ($releases) { throw 'A release already exists. Do not replace the signing identity.' }
New-Item -ItemType Directory -Path $folder -Force | Out-Null
function Read-Secret([string]$message) {
    $secure = Read-Host $message -AsSecureString
    $ptr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
    try { [Runtime.InteropServices.Marshal]::PtrToStringBSTR($ptr) }
    finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($ptr); $secure.Dispose() }
}
function Set-GitHubSecret([string]$name,[string]$value) {
    $start = New-Object System.Diagnostics.ProcessStartInfo
    $start.FileName = $gh
    $start.Arguments = "secret set $name --repo $repo"
    $start.UseShellExecute = $false
    $start.RedirectStandardInput = $true
    $process = [System.Diagnostics.Process]::Start($start)
    try {
        $process.StandardInput.Write($value)
        $process.StandardInput.Close()
        $process.WaitForExit()
        if ($process.ExitCode -ne 0) { throw "Cannot configure $name." }
    } finally { $process.Dispose() }
}
$newKey = -not (Test-Path -LiteralPath $key)
$certFile = Join-Path ([System.IO.Path]::GetTempPath()) ([guid]::NewGuid().ToString() + '.der')
try {
    $password = Read-Secret 'New signing key password (at least 12 ASCII characters) or existing key password'
    if ($password -notmatch '^[!-~]{12,128}$') { throw 'Use 12-128 printable ASCII characters, without spaces.' }
    if ($newKey) {
        $again = Read-Secret 'Repeat password; save it in your password manager'
        if ($password -cne $again) { throw 'Passwords differ.' }
        $again = $null
    }
    $env:PLANNER_SIGNING_PASSWORD = $password
    if ($newKey) {
        & $keytool -genkeypair -keystore $key -storetype PKCS12 -alias $alias -keyalg RSA -keysize 3072 -validity 10000 -dname 'CN=Planner Android' '-storepass:env' PLANNER_SIGNING_PASSWORD '-keypass:env' PLANNER_SIGNING_PASSWORD
        if ($LASTEXITCODE -ne 0) { throw 'Key generation failed.' }
    }
    & $keytool -exportcert -keystore $key -storetype PKCS12 -alias $alias '-storepass:env' PLANNER_SIGNING_PASSWORD -file $certFile
    if ($LASTEXITCODE -ne 0) { throw 'Key verification failed.' }
    $fingerprint = (Get-FileHash -Algorithm SHA256 -LiteralPath $certFile).Hash.ToLowerInvariant()
    $keyB64 = [Convert]::ToBase64String([IO.File]::ReadAllBytes($key))
    Write-Host "Encrypted key: $key"
    Write-Host "Certificate SHA256: $fingerprint"
    Write-Host "Store a private backup of the encrypted key and save its password separately."
    $confirm = Read-Host "Configure Actions secrets in $repo and start the tested release? Type YES"
    if ($confirm -cne 'YES') { throw 'Cancelled; no secrets transmitted.' }
    Set-GitHubSecret 'NATIVE_KEYSTORE_B64' $keyB64
    Set-GitHubSecret 'NATIVE_KEYSTORE_PASSWORD' $password
    Set-GitHubSecret 'NATIVE_KEY_ALIAS' $alias
    Set-GitHubSecret 'NATIVE_CERT_SHA256' $fingerprint
    & $gh workflow run native-android-ci.yml -R $repo --ref main -f publish=true
    if ($LASTEXITCODE -ne 0) { throw 'Could not start release workflow. Secrets are configured.' }
    Write-Host 'Release started: https://github.com/usovox1-maker/Planner-Android/actions'
} finally {
    Remove-Item Env:PLANNER_SIGNING_PASSWORD -ErrorAction SilentlyContinue
    Remove-Item -LiteralPath $certFile -ErrorAction SilentlyContinue
    $password = $null; $again = $null; $keyB64 = $null
}
