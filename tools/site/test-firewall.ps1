<#
.SYNOPSIS
  Tests of tools\site\firewall.ps1 on constructed rules: no firewall rule is read or changed. Exit 1 on a failure.

.EXAMPLE
  powershell -NoProfile -ExecutionPolicy Bypass -File tools\site\test-firewall.ps1
#>
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'firewall.ps1')
$script:failed = 0
$script:count = 0
$exe = 'C:\Program Files\Java\jdk-21\bin\javaw.exe'

function New-Rule([hashtable]$change = @{}) {
    $r = @{
        name = 'a rule'; enabled = $true; direction = 'Inbound'; action = 'Allow'; profile = 'Any'; program = $exe
        protocol = 'TCP'; localPort = @('8801'); remotePort = @('Any'); localAddress = @('Any'); remoteAddress = @('LocalSubnet')
    }
    foreach ($k in $change.Keys) { $r[$k] = $change[$k] }
    [pscustomobject]$r
}
function Assert-Is([string]$what, $actual, $expected) {
    $script:count++
    if ($actual -ne $expected) { $script:failed++; Write-Host "FAIL $what (got $actual, want $expected)" }
}

Assert-Is 'the rule itself' (Test-SiteRule (New-Rule) 8801 $exe) $true
Assert-Is 'path in lower case' (Test-SiteRule (New-Rule @{ program = $exe.ToLowerInvariant() }) 8801 $exe) $true
Assert-Is 'protocol by number' (Test-SiteRule (New-Rule @{ protocol = '6' }) 8801 $exe) $true
Assert-Is 'all three profiles listed' (Test-SiteRule (New-Rule @{ profile = 'Domain, Private, Public' }) 8801 $exe) $true
Assert-Is 'the port changed' (Test-SiteRule (New-Rule) 8802 $exe) $false
Assert-Is 'the JDK changed' (Test-SiteRule (New-Rule) 8801 'C:\Program Files\Java\jdk-25\bin\javaw.exe') $false
$near = @(
    @{ enabled = $false }, @{ direction = 'Outbound' }, @{ action = 'Block' }, @{ profile = 'Private' },
    @{ profile = 'Domain, Private' }, @{ protocol = 'UDP' }, @{ protocol = 'Any' }, @{ localPort = @('Any') },
    @{ localPort = @('8801', '8802') }, @{ localPort = @('8800-8802') }, @{ remotePort = @('5000') },
    @{ localAddress = @('192.0.2.1') }, @{ remoteAddress = @('Any') }, @{ remoteAddress = @('192.0.2.0/24') },
    @{ remoteAddress = @('LocalSubnet', '192.0.2.1') }, @{ program = 'Any' }, @{ program = 'C:\Program Files\Java\jdk-21\bin\java.exe' }
)
foreach ($c in $near) { Assert-Is "not the rule: $($c.Keys) = $($c.Values)" (Test-SiteRule (New-Rule $c) 8801 $exe) $false }

# What an unanswered prompt leaves: Block, one profile, any port, any address.
$prompt = @{ action = 'Block'; profile = 'Public'; localPort = @('Any'); remoteAddress = @('Any') }
function New-Block([hashtable]$change = @{}) {
    $h = $prompt.Clone()
    foreach ($k in $change.Keys) { $h[$k] = $change[$k] }
    New-Rule $h
}
Assert-Is 'the prompt''s Block' (Test-BlockingRule (New-Block) 8801 $exe) $true
foreach ($c in @(@{ protocol = 'Any' }, @{ localPort = @('8801') }, @{ localPort = @('80', '8801') }, @{ localPort = @('8000-9000') }, @{ program = $exe.ToLowerInvariant() })) {
    Assert-Is "blocks: $($c.Keys) = $($c.Values)" (Test-BlockingRule (New-Block $c) 8801 $exe) $true
}
foreach ($c in @(@{ enabled = $false }, @{ direction = 'Outbound' }, @{ action = 'Allow' }, @{ protocol = 'UDP' }, @{ localPort = @('80') }, @{ localPort = @('9000-9100') }, @{ program = 'C:\other\javaw.exe' })) {
    Assert-Is "does not block: $($c.Keys) = $($c.Values)" (Test-BlockingRule (New-Block $c) 8801 $exe) $false
}

Assert-Is 'environment variable in a path' (Resolve-ProgramPath '%SystemRoot%\x.exe') (Join-Path $env:SystemRoot 'x.exe').ToLowerInvariant()

# The whole state, over a stubbed list.
$script:stub = @()
function Get-ProgramRules([string]$program) { $script:stub }
Assert-Is 'no rule: not allowed' (Get-SiteFirewallState 8801 $exe).allowed $false
$script:stub = @((New-Rule @{ enabled = $false }), (New-Rule))
Assert-Is 'the rule among others: allowed' (Get-SiteFirewallState 8801 $exe).allowed $true
Assert-Is 'the rule among others: nothing blocks' (Get-SiteFirewallState 8801 $exe).blocking.Count 0
$script:stub = @((New-Rule), (New-Block @{ name = 'javaw' }))
Assert-Is 'a Block beside it is named' ((Get-SiteFirewallState 8801 $exe).blocking -join ',') 'javaw'

if ($script:failed -gt 0) { Write-Host "site firewall tests: $($script:failed) of $($script:count) failed"; exit 1 }
Write-Host "site firewall tests: $($script:count) passed"
exit 0
