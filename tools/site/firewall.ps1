<#
.SYNOPSIS
  The home site's reading of the Windows Firewall, dot-sourced by install.ps1 and status.ps1 (-ExternalProxy
  mode; docs/reference/home-site.md). Read-only: nothing here creates, changes or removes a rule. Tests on
  constructed rules: tools\site\test-firewall.ps1.
#>

# One spelling per program path: rules made by Windows hold it in lower case, or with %ProgramFiles%.
function Resolve-ProgramPath([string]$path) {
    if (-not $path -or $path -eq 'Any' -or $path -eq 'System') { return $path }
    $p = [Environment]::ExpandEnvironmentVariables($path)
    try { [IO.Path]::GetFullPath($p).ToLowerInvariant() } catch { $p.ToLowerInvariant() }
}

# Every rule that names $program, as plain objects (the shape Test-SiteRule and Test-BlockingRule read).
function Get-ProgramRules([string]$program) {
    $want = Resolve-ProgramPath $program
    # A rule this user may not read ends in an error of its own; the others are still listed.
    $filters = @(Get-NetFirewallApplicationFilter -ErrorAction SilentlyContinue)
    if ($filters.Count -eq 0) { throw 'the Windows Firewall rules could not be read' }
    foreach ($f in $filters) {
        if ((Resolve-ProgramPath $f.Program) -ne $want) { continue }
        $r = $f | Get-NetFirewallRule
        $ports = $r | Get-NetFirewallPortFilter
        $addresses = $r | Get-NetFirewallAddressFilter
        [pscustomobject]@{
            name = [string]$r.DisplayName; enabled = ([string]$r.Enabled -eq 'True'); direction = [string]$r.Direction
            action = [string]$r.Action; profile = [string]$r.Profile; program = [string]$f.Program
            protocol = [string]$ports.Protocol; localPort = @($ports.LocalPort); remotePort = @($ports.RemotePort)
            localAddress = @($addresses.LocalAddress); remoteAddress = @($addresses.RemoteAddress)
        }
    }
}

# Is it the rule the site needs: enabled, inbound, allow, TCP, this port only, this program, from the local
# subnet only, on every profile, and not narrowed in another way?
function Test-SiteRule($rule, [int]$port, [string]$program) {
    $rule.enabled -and $rule.direction -eq 'Inbound' -and $rule.action -eq 'Allow' -and
        (@('TCP', '6') -contains $rule.protocol) -and
        ((@($rule.localPort) -join ',') -eq "$port") -and ((@($rule.remotePort) -join ',') -eq 'Any') -and
        ((@($rule.localAddress) -join ',') -eq 'Any') -and ((@($rule.remoteAddress) -join ',') -eq 'LocalSubnet') -and
        (@('Any', 'Domain, Private, Public') -contains $rule.profile) -and
        ((Resolve-ProgramPath $rule.program) -eq (Resolve-ProgramPath $program))
}

# Does a list of ports as a rule holds it ('Any', '8801', '8000-9000') cover $port?
function Test-PortCovered($ports, [int]$port) {
    foreach ($p in @($ports)) {
        if ($p -eq 'Any' -or $p -eq "$port") { return $true }
        if ("$p" -match '^(\d+)-(\d+)$' -and $port -ge [int]$matches[1] -and $port -le [int]$matches[2]) { return $true }
    }
    $false
}

# An enabled inbound Block rule for this program that covers the port beats every Allow, whatever profile or
# remote address it names (an unanswered Windows prompt leaves one).
function Test-BlockingRule($rule, [int]$port, [string]$program) {
    $rule.enabled -and $rule.direction -eq 'Inbound' -and $rule.action -eq 'Block' -and
        (@('TCP', '6', 'Any') -contains $rule.protocol) -and (Test-PortCovered $rule.localPort $port) -and
        ((Resolve-ProgramPath $rule.program) -eq (Resolve-ProgramPath $program))
}

# What the firewall says about the site's port: @{ allowed = <bool>; blocking = <names> }.
function Get-SiteFirewallState([int]$port, [string]$program) {
    $rules = @(Get-ProgramRules $program)
    @{
        allowed = @($rules | Where-Object { Test-SiteRule $_ $port $program }).Count -gt 0
        blocking = @($rules | Where-Object { Test-BlockingRule $_ $port $program } | ForEach-Object { $_.name })
    }
}
