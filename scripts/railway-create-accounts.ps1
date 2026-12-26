<#
.SYNOPSIS
    Asks for five demo accounts and hands their addresses and BCrypt password hashes to Railway.

.DESCRIPTION
    This script does not connect to the database. You choose an e-mail address and a different password
    (12 characters or more) for each account; password typing is hidden. Passwords never leave this computer:
    the addresses and BCrypt hashes are stored in the variables BOOTSTRAP_ACCOUNT_EMAILS and
    BOOTSTRAP_ACCOUNT_HASHES of the procureflow-app service, where the one-off bootstrap (deploy\db-bootstrap)
    reads them and creates the accounts. Delete both variables afterwards.
    Keep the passwords in a password manager: they cannot be read back.
#>
$ErrorActionPreference = 'Stop'

function Stop-Setup([string]$Message) {
    Write-Host $Message -ForegroundColor Red
    exit 1
}

# Runs a program and writes $Text to its standard input (UTF-8, no byte order mark), so that nothing
# secret appears in a process argument list.
function Invoke-WithInput([string]$File, [string]$Arguments, [string]$Text) {
    try { [Console]::InputEncoding = New-Object System.Text.UTF8Encoding($false) } catch { }
    $info = New-Object System.Diagnostics.ProcessStartInfo
    $info.FileName = $File
    $info.Arguments = $Arguments
    $info.UseShellExecute = $false
    $info.RedirectStandardInput = $true
    $info.RedirectStandardOutput = $true
    $process = [System.Diagnostics.Process]::Start($info)
    $bytes = (New-Object System.Text.UTF8Encoding($false)).GetBytes($Text)
    $process.StandardInput.BaseStream.Write($bytes, 0, $bytes.Length)
    $process.StandardInput.Close()
    $output = $process.StandardOutput.ReadToEnd()
    $process.WaitForExit()
    return New-Object psobject -Property @{ ExitCode = $process.ExitCode; Output = $output }
}

function Read-Hidden([string]$Prompt) {
    $secure = Read-Host $Prompt -AsSecureString
    return (New-Object System.Net.NetworkCredential('', $secure)).Password
}

# Same order as in deploy\db-bootstrap\bootstrap.sh.
$accounts = @('IT employee', 'IT manager', 'Second IT manager', 'HR manager', 'Finance officer')

$railway = Join-Path $env:APPDATA 'npm\node_modules\@railway\cli\bin\railway.exe'
if (-not (Test-Path $railway)) { Stop-Setup 'railway.exe was not found. Install the Railway CLI first.' }
$jar = Get-ChildItem (Join-Path $env:USERPROFILE '.m2\repository\org\springframework\security\spring-security-crypto') -Recurse -Filter 'spring-security-crypto-*.jar' -ErrorAction SilentlyContinue |
    Where-Object { $_.Name -notmatch 'sources|javadoc' } | Sort-Object LastWriteTime | Select-Object -Last 1
if (-not $jar) { Stop-Setup 'spring-security-crypto was not found in the Maven cache. Run the backend tests once first.' }

$emails = @()
foreach ($account in $accounts) {
    while ($true) {
        $email = (Read-Host "E-mail address for the $account").Trim().ToLowerInvariant()
        if ($email -cnotmatch '^[a-z0-9._-]+@[a-z0-9-]+(\.[a-z0-9-]+)+$') { Write-Host 'Enter a plain address such as name@example.com.'; continue }
        if ($emails -ccontains $email) { Write-Host 'Already used: choose a different address.'; continue }
        $emails += $email
        break
    }
}

Write-Host 'Choose a different password of at least 12 characters for each account.'
$passwords = @()
foreach ($email in $emails) {
    while ($true) {
        $first = Read-Hidden "Password for $email"
        if ($first.Length -lt 12) { Write-Host 'Too short: use at least 12 characters.'; continue }
        if ([System.Text.Encoding]::UTF8.GetByteCount($first) -gt 72) { Write-Host 'Too long: 72 bytes at most.'; continue }
        if ($passwords -ccontains $first) { Write-Host 'Already used for another account: choose a different one.'; continue }
        if ((Read-Hidden 'Repeat it') -cne $first) { Write-Host 'The two entries differ.'; continue }
        $passwords += $first
        break
    }
}

# The same BCrypt cost (12) as the application.
$hasher = @'
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import org.springframework.security.crypto.bcrypt.BCrypt;

public class Hash {
    public static void main(String[] args) throws Exception {
        var in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        for (String line; (line = in.readLine()) != null; ) {
            System.out.println(BCrypt.hashpw(line, BCrypt.gensalt("$2a", 12)));
        }
    }
}
'@
$source = Join-Path ([System.IO.Path]::GetTempPath()) 'ProcureFlowHash.java'
Set-Content -Path $source -Value $hasher -Encoding ASCII
try {
    $java = (Get-Command java).Source
    $hashed = Invoke-WithInput $java "-cp `"$($jar.FullName)`" `"$source`"" (($passwords -join "`n") + "`n")
} finally {
    Remove-Item $source -ErrorAction SilentlyContinue
    $passwords = $null
    $first = $null
}
$hashes = @($hashed.Output -split "`r?`n" | Where-Object { $_ })
if ($hashed.ExitCode -ne 0 -or $hashes.Count -ne $emails.Count -or @($hashes | Where-Object { $_ -cnotmatch '^\$2a\$12\$[./A-Za-z0-9]{53}$' }).Count) {
    Stop-Setup 'The passwords could not be hashed. Nothing was sent.'
}

$values = @{ BOOTSTRAP_ACCOUNT_EMAILS = ($emails -join ','); BOOTSTRAP_ACCOUNT_HASHES = ($hashes -join ',') }
foreach ($name in $values.Keys) {
    $set = Invoke-WithInput $railway "variable set $name --stdin --skip-deploys --service procureflow-app --environment production" $values[$name]
    if ($set.ExitCode -ne 0) { Stop-Setup 'Railway did not accept a value. Check "railway.cmd status" and run this again.' }
}
Write-Host 'ACCOUNTS SENT TO RAILWAY. They are created by the next bootstrap run.' -ForegroundColor Green
