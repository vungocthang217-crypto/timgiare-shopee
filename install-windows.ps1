param(
    [string]$InstallRoot = "C:\ShopeeBot",
    [switch]$Reconfigure
)

$ErrorActionPreference = "Stop"
$ProgressPreference = "SilentlyContinue"
$repoUrl = "https://github.com/vungocthang217-crypto/timgiare-shopee.git"
$projectDir = Join-Path $InstallRoot "timgiare-shopee"
$edgeProfile = Join-Path $InstallRoot "edge-profile"

function Refresh-Path {
    $machinePath = [Environment]::GetEnvironmentVariable("Path", "Machine")
    $userPath = [Environment]::GetEnvironmentVariable("Path", "User")
    $knownPaths = [Collections.Generic.List[string]]::new()
    $knownPaths.Add("$env:ProgramFiles\Git\cmd")
    $knownPaths.Add("$env:ProgramFiles\nodejs")
    $javaRoots = @(
        Get-ChildItem -Path "$env:ProgramFiles\Microsoft" `
            -Directory -Filter "jdk-17*" -ErrorAction SilentlyContinue
        Get-ChildItem -Path "$env:ProgramFiles\Eclipse Adoptium" `
            -Directory -Filter "jdk-17*" -ErrorAction SilentlyContinue
        Get-ChildItem -Path "$env:ProgramFiles\Java" `
            -Directory -Filter "jdk-17*" -ErrorAction SilentlyContinue
    )
    foreach ($javaRoot in $javaRoots) {
        $knownPaths.Add((Join-Path $javaRoot.FullName "bin"))
    }
    $existingKnownPaths = @($knownPaths | Where-Object { Test-Path -LiteralPath $_ })
    $env:Path = (@($machinePath, $userPath) + $existingKnownPaths) -join ";"
}

function Ensure-WingetPackage([string]$CommandName, [string]$PackageId, [string]$DisplayName) {
    Refresh-Path
    if (Get-Command $CommandName -ErrorAction SilentlyContinue) { return }
    $winget = Get-Command winget.exe -ErrorAction SilentlyContinue
    if (-not $winget) {
        throw "May chua co winget. Hay cai App Installer/winget cua Microsoft roi chay lai lenh."
    }
    & $winget.Source list --id $PackageId --exact --accept-source-agreements | Out-Null
    if ($LASTEXITCODE -eq 0) {
        Refresh-Path
        if (Get-Command $CommandName -ErrorAction SilentlyContinue) { return }
        if ($CommandName -eq "msedge.exe") { return }
        throw "$DisplayName da cai nhung Windows chua tim thay lenh. Hay khoi dong lai PowerShell roi chay lai."
    }
    Write-Host "Dang cai $DisplayName..." -ForegroundColor Cyan
    & $winget.Source install --id $PackageId --exact --silent `
        --accept-package-agreements --accept-source-agreements
    if ($LASTEXITCODE -ne 0) { throw "Khong cai duoc $DisplayName (ma loi $LASTEXITCODE)." }
    Refresh-Path
}

function Set-EnvValue([string]$Path, [string]$Name, [string]$Value) {
    $lines = [Collections.Generic.List[string]](Get-Content -LiteralPath $Path)
    $prefix = "$Name="
    $updated = $false
    for ($index = 0; $index -lt $lines.Count; $index++) {
        if ($lines[$index].StartsWith($prefix, [StringComparison]::Ordinal)) {
            $lines[$index] = "$prefix$Value"
            $updated = $true
            break
        }
    }
    if (-not $updated) { $lines.Add("$prefix$Value") }
    Set-Content -LiteralPath $Path -Value $lines -Encoding UTF8
}

function Get-EnvValue([string]$Path, [string]$Name) {
    $prefix = "$Name="
    $line = Get-Content -LiteralPath $Path | Where-Object {
        $_.StartsWith($prefix, [StringComparison]::Ordinal)
    } | Select-Object -First 1
    if ($null -eq $line) { return "" }
    return $line.Substring($prefix.Length)
}

function Read-SecretText([string]$Prompt) {
    $secure = Read-Host $Prompt -AsSecureString
    $pointer = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
    try {
        return [Runtime.InteropServices.Marshal]::PtrToStringBSTR($pointer)
    } finally {
        [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($pointer)
    }
}

function Get-Sha256([string]$Value) {
    $sha = [Security.Cryptography.SHA256]::Create()
    try {
        $bytes = [Text.Encoding]::UTF8.GetBytes($Value)
        return ([BitConverter]::ToString($sha.ComputeHash($bytes))).Replace("-", "").ToLowerInvariant()
    } finally {
        $sha.Dispose()
    }
}

Write-Host "=== CAI BOT TIMGIARE SHOPEE TREN WINDOWS ===" -ForegroundColor Green
New-Item -ItemType Directory -Path $InstallRoot -Force | Out-Null

Ensure-WingetPackage "git.exe" "Git.Git" "Git"
Ensure-WingetPackage "javac.exe" "Microsoft.OpenJDK.17" "Java JDK 17"
Ensure-WingetPackage "node.exe" "OpenJS.NodeJS.LTS" "Node.js LTS"

$edgeCandidates = @(@(
        "${env:ProgramFiles(x86)}\Microsoft\Edge\Application\msedge.exe",
        "$env:ProgramFiles\Microsoft\Edge\Application\msedge.exe"
    ) | Where-Object { $_ -and (Test-Path -LiteralPath $_) })
if (-not $edgeCandidates) {
    Ensure-WingetPackage "msedge.exe" "Microsoft.Edge" "Microsoft Edge"
    $edgeCandidates = @(@(
            "${env:ProgramFiles(x86)}\Microsoft\Edge\Application\msedge.exe",
            "$env:ProgramFiles\Microsoft\Edge\Application\msedge.exe"
        ) | Where-Object { $_ -and (Test-Path -LiteralPath $_) })
}
if (-not $edgeCandidates) { throw "Khong tim thay Microsoft Edge sau khi cai." }
$edgeExe = [string]$edgeCandidates[0]

if (Test-Path -LiteralPath (Join-Path $projectDir ".git")) {
    Write-Host "Dang cap nhat ma nguon..." -ForegroundColor Cyan
    & git -c credential.helper= -C $projectDir pull --ff-only
    if ($LASTEXITCODE -ne 0) { throw "Khong cap nhat duoc ma nguon. Kiem tra thay doi cuc bo." }
} elseif (Test-Path -LiteralPath $projectDir) {
    throw "Thu muc $projectDir da ton tai nhung khong phai Git repository. Hay doi InstallRoot."
} else {
    Write-Host "Dang tai ma nguon tu GitHub..." -ForegroundColor Cyan
    & git -c credential.helper= clone $repoUrl $projectDir
    if ($LASTEXITCODE -ne 0) { throw "Khong tai duoc repository GitHub." }
}

Set-Location $projectDir
$envFile = Join-Path $projectDir ".env"
if (-not (Test-Path -LiteralPath $envFile)) {
    Copy-Item -LiteralPath (Join-Path $projectDir ".env.example") -Destination $envFile
}

Set-EnvValue $envFile "APP_PORT" "8080"
Set-EnvValue $envFile "WEB_ENABLED" "false"
Set-EnvValue $envFile "BIND_ADDRESS" "127.0.0.1"
Set-EnvValue $envFile "SHOPEE_BROWSER_SHORTENER_SCRIPT" "scripts/shopee-custom-link.mjs"
Set-EnvValue $envFile "SHOPEE_BROWSER_PRODUCT_SCRIPT" "scripts/shopee-product-info.mjs"
Set-EnvValue $envFile "SHOPEE_BROWSER_COMMISSION_SCRIPT" "scripts/shopee-product-commission.mjs"
Set-EnvValue $envFile "SHOPEE_SESSION_KEEPALIVE_MINUTES" "10"
Set-EnvValue $envFile "BOT_USERS_FILE" "data/bot-users.enc"
Set-EnvValue $envFile "BOT_MASTER_KEY_FILE" "secrets/bot-master.key"

$currentToken = Get-EnvValue $envFile "TELEGRAM_BOT_TOKEN"
if ($Reconfigure -or -not $currentToken -or $currentToken -eq "replace-with-token-from-botfather") {
    $token = Read-SecretText "Nhap TELEGRAM_BOT_TOKEN (ky tu se bi an)"
    if (-not $token) { throw "TELEGRAM_BOT_TOKEN khong duoc de trong." }
    Set-EnvValue $envFile "TELEGRAM_BOT_TOKEN" $token
    $token = $null
}

$currentGeminiKey = Get-EnvValue $envFile "GEMINI_API_KEY"
if ($Reconfigure -or -not $currentGeminiKey) {
    $geminiKey = Read-SecretText "Nhap GEMINI_API_KEY chung cua chu bot (Enter neu chua co)"
    if ($geminiKey) {
        Set-EnvValue $envFile "GEMINI_API_KEY" $geminiKey
    }
    $geminiKey = $null
}

$currentPasswordHash = Get-EnvValue $envFile "BOT_ACCESS_PASSWORD_SHA256"
if ($Reconfigure -or -not $currentPasswordHash -or
        $currentPasswordHash -eq "replace-with-64-character-sha256-hex") {
    $password = Read-SecretText "Tao mat khau truy cap bot (ky tu se bi an)"
    if (-not $password) { throw "Mat khau truy cap bot khong duoc de trong." }
    Set-EnvValue $envFile "BOT_ACCESS_PASSWORD_SHA256" (Get-Sha256 $password)
    $password = $null
}

New-Item -ItemType Directory -Path (Join-Path $projectDir "data") -Force | Out-Null
New-Item -ItemType Directory -Path (Join-Path $projectDir "secrets") -Force | Out-Null
New-Item -ItemType Directory -Path $edgeProfile -Force | Out-Null

$debugReady = $false
try {
    Invoke-RestMethod -Uri "http://127.0.0.1:9223/json/version" -TimeoutSec 2 | Out-Null
    $debugReady = $true
} catch {}

if (-not $debugReady) {
    Write-Host "Dang mo Edge profile rieng..." -ForegroundColor Cyan
    Start-Process -FilePath $edgeExe -ArgumentList @(
        "--remote-debugging-port=9223",
        "--user-data-dir=$edgeProfile",
        "https://affiliate.shopee.vn/offer/custom_link"
    )
}

Write-Host ""
Write-Host "HAY DANG NHAP SHOPEE AFFILIATE TREN CUA SO EDGE VUA MO." -ForegroundColor Yellow
Read-Host "Dang nhap xong, nhan Enter de bat bot"

try {
    $pages = Invoke-RestMethod -Uri "http://127.0.0.1:9223/json/list" -TimeoutSec 5
    $loggedIn = @($pages | Where-Object {
        $_.type -eq "page" -and $_.url -like "https://affiliate.shopee.vn/*"
    }).Count -gt 0
    if (-not $loggedIn) {
        Write-Warning "Chua thay trang Shopee Affiliate da dang nhap. Bot van duoc bat, nhung ban can dang nhap lai Edge."
    }
} catch {
    throw "Khong ket noi duoc Edge cong 9223. Khong the bat bot."
}

$existing = Get-NetTCPConnection -LocalPort 8080 -State Listen -ErrorAction SilentlyContinue
if ($existing) {
    Write-Host "Bot da chay tai cong 8080; khong tao them tien trinh." -ForegroundColor Yellow
} else {
    Start-Process -FilePath "cmd.exe" -ArgumentList "/k", "run.bat" -WorkingDirectory $projectDir
    Write-Host "Da bat bot trong cua so moi." -ForegroundColor Green
}

Write-Host "Thu muc cai dat: $projectDir"
Write-Host "Lan sau chi can mo Edge profile nay va chay run.bat."
