param(
    [Parameter(Position = 0)]
    [string]$Command = 'help',

    [Parameter(Position = 1, ValueFromRemainingArguments = $true)]
    [string[]]$Rest
)

$ErrorActionPreference = 'Stop'
$BaseUrl = if ($env:CLI_API_BASE_URL) { $env:CLI_API_BASE_URL.TrimEnd('/') } else { 'http://127.0.0.1:8080' }
$Api = "$BaseUrl/api/v1"
$Timeout = if ($env:CLI_TIMEOUT) { [int]$env:CLI_TIMEOUT } else { 30 }

function Show-Usage {
    @'
media-importer CLI (PowerShell)

Usage:
  media-importer.ps1 add <magnet-or-http-url> [-Title TITLE] [-Year YEAR] [-Type movie|tv]
  media-importer.ps1 list [-Status STATUS] [-MovieDeleted true|false] [-Query TEXT] [-Page N] [-Size N]
  media-importer.ps1 status <id>
  media-importer.ps1 watch <id> [-Interval SECONDS]
  media-importer.ps1 pause <id>
  media-importer.ps1 resume <id>
  media-importer.ps1 retry <id>
  media-importer.ps1 cancel <id> [-DeleteFiles]
  media-importer.ps1 files <id>
  media-importer.ps1 resolve <id> [-Title TITLE] [-Year YEAR] [-FileIndex N]
  media-importer.ps1 import <id>
  media-importer.ps1 delete-movie <id> -Yes [-ExpectedJobs N]
  media-importer.ps1 redownload <id>
  media-importer.ps1 health
  media-importer.ps1 help

Environment:
  CLI_API_BASE_URL  API base URL (default http://127.0.0.1:8080)
  CLI_TIMEOUT       request timeout in seconds (default 30)

Every command prints JSON.
'@
}

function Invoke-Api {
    param(
        [string]$Method,
        [string]$Path,
        $Body = $null
    )
    $parameters = @{
        Method      = $Method
        Uri         = "$Api$Path"
        TimeoutSec  = $Timeout
        ErrorAction = 'Stop'
    }
    if ($null -ne $Body) {
        $parameters.ContentType = 'application/json'
        $parameters.Body = ($Body | ConvertTo-Json -Depth 8 -Compress)
    }
    try {
        $result = Invoke-RestMethod @parameters
        if ($null -eq $result) { '{}' } else { $result | ConvertTo-Json -Depth 12 }
    }
    catch {
        $details = $null
        try {
            if ($null -ne $_.ErrorDetails -and -not [string]::IsNullOrWhiteSpace($_.ErrorDetails.Message)) {
                $details = $_.ErrorDetails.Message
            }
        }
        catch {
        }
        if ([string]::IsNullOrWhiteSpace($details)) {
            try {
                $response = $_.Exception.Response
                if ($null -ne $response) {
                    if ($null -ne $response.PSObject.Methods['GetResponseStream']) {
                        $stream = $response.GetResponseStream()
                        if ($null -ne $stream) {
                            $reader = New-Object System.IO.StreamReader($stream)
                            $details = $reader.ReadToEnd()
                            $reader.Dispose()
                        }
                    }
                    elseif ($null -ne $response.Content) {
                        $details = $response.Content.ReadAsStringAsync().GetAwaiter().GetResult()
                    }
                }
            }
            catch {
            }
        }
        if ([string]::IsNullOrWhiteSpace($details)) {
            $details = $_.Exception.Message
        }
        Write-Error $details -ErrorAction Continue
        exit 1
    }
}

function Get-OptionValue {
    param([string[]]$Items, [string]$Name)
    for ($i = 0; $i -lt $Items.Count; $i++) {
        if ($Items[$i] -ieq $Name -and $i + 1 -lt $Items.Count) {
            return $Items[$i + 1]
        }
    }
    return $null
}

switch ($Command.ToLowerInvariant()) {
    'add' {
        if ($Rest.Count -lt 1) { throw 'add requires a magnet link or torrent URL' }
        $body = @{ source = $Rest[0] }
        $title = Get-OptionValue $Rest '-Title'
        $year = Get-OptionValue $Rest '-Year'
        if ($title) { $body.title = $title }
        if ($year) { $body.year = [int]$year }
        if ($Rest -contains '-Type') {
            $mediaType = Get-OptionValue $Rest '-Type'
            if ($mediaType -notin @('movie', 'tv')) { throw '-Type requires movie or tv' }
            $body.mediaType = $mediaType.ToUpperInvariant()
        }
        Invoke-Api -Method Post -Path '/jobs' -Body $body
    }
    'list' {
        $query = @('page=0', 'size=20')
        $status = Get-OptionValue $Rest '-Status'
        $search = Get-OptionValue $Rest '-Query'
        $page = Get-OptionValue $Rest '-Page'
        $size = Get-OptionValue $Rest '-Size'
        $movieDeleted = Get-OptionValue $Rest '-MovieDeleted'
        if ($status) { $query += 'status=' + [uri]::EscapeDataString($status) }
        if ($Rest -contains '-MovieDeleted') {
            if ($movieDeleted -notin @('true', 'false')) { throw '-MovieDeleted requires true or false' }
            $query += "movieDeleted=$($movieDeleted.ToLowerInvariant())"
        }
        if ($search) { $query += 'q=' + [uri]::EscapeDataString($search) }
        if ($page) { $query[0] = "page=$page" }
        if ($size) { $query[1] = "size=$size" }
        Invoke-Api -Method Get -Path ("/jobs?" + ($query -join '&'))
    }
    'status' {
        if ($Rest.Count -lt 1) { throw 'status requires a job id' }
        Invoke-Api -Method Get -Path "/jobs/$($Rest[0])"
    }
    'files' {
        if ($Rest.Count -lt 1) { throw 'files requires a job id' }
        Invoke-Api -Method Get -Path "/jobs/$($Rest[0])/files"
    }
    { $_ -in @('pause', 'resume', 'retry', 'import') } {
        if ($Rest.Count -lt 1) { throw "$Command requires a job id" }
        Invoke-Api -Method Post -Path "/jobs/$($Rest[0])/$($Command.ToLowerInvariant())"
    }
    'delete-movie' {
        if ($Rest.Count -lt 2 -or $Rest[1] -ne '-Yes') {
            throw 'Use delete-movie <id> -Yes to permanently delete the imported files'
        }
        $id = [uri]::EscapeDataString($Rest[0])
        $path = "/jobs/$id/movie"
        if ($Rest.Count -ne 2) {
            $count = 0
            if ($Rest.Count -ne 4 -or $Rest[2] -ne '-ExpectedJobs' -or
                ![int]::TryParse($Rest[3], [ref]$count) -or $count -lt 1) {
                throw '-ExpectedJobs requires a positive count'
            }
            $path += "?expectedJobs=$count"
        }
        Invoke-Api -Method Delete -Path $path
    }
    'redownload' {
        if ($Rest.Count -ne 1) { throw 'redownload requires one job id' }
        $id = [uri]::EscapeDataString($Rest[0])
        Invoke-Api -Method Post -Path "/jobs/$id/redownload"
    }
    'cancel' {
        if ($Rest.Count -lt 1) { throw 'cancel requires a job id' }
        $delete = $false
        if ($Rest -contains '-DeleteFiles') { $delete = $true }
        Invoke-Api -Method Post -Path "/jobs/$($Rest[0])/cancel?deleteFiles=$($delete.ToString().ToLowerInvariant())"
    }
    'resolve' {
        if ($Rest.Count -lt 1) { throw 'resolve requires a job id' }
        $body = @{}
        $title = Get-OptionValue $Rest '-Title'
        $year = Get-OptionValue $Rest '-Year'
        $fileIndex = Get-OptionValue $Rest '-FileIndex'
        if ($title) { $body.title = $title }
        if ($year) { $body.year = [int]$year }
        if ($fileIndex) { $body.fileIndex = [int]$fileIndex }
        Invoke-Api -Method Post -Path "/jobs/$($Rest[0])/resolve" -Body $body
    }
    'watch' {
        if ($Rest.Count -lt 1) { throw 'watch requires a job id' }
        $interval = Get-OptionValue $Rest '-Interval'
        if (-not $interval) { $interval = 5 }
        while ($true) {
            $raw = Invoke-RestMethod -Method Get -Uri "$Api/jobs/$($Rest[0])" -TimeoutSec $Timeout
            $raw | ConvertTo-Json -Depth 12
            if ($raw.status -in @('COMPLETED', 'CANCELLED', 'FAILED', 'NEEDS_REVIEW')) { break }
            Start-Sleep -Seconds ([int]$interval)
        }
    }
    'health' {
        try {
            $result = Invoke-RestMethod -Method Get -Uri "$BaseUrl/actuator/health" -TimeoutSec $Timeout
            $result | ConvertTo-Json -Depth 8
        }
        catch {
            Write-Error $_.Exception.Message -ErrorAction Continue
            exit 1
        }
    }
    'help' {
        Show-Usage
    }
    default {
        Show-Usage
        throw "Unknown command: $Command"
    }
}
