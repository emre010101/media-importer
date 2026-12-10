param(
    [switch]$Web,
    [switch]$Jellyfin,
    [switch]$Up
)

$ErrorActionPreference = 'Stop'
Push-Location (Join-Path $PSScriptRoot '..')
try {
    $profiles = @()
    if ($Web) { $profiles += '--profile', 'web' }
    if ($Jellyfin) { $profiles += '--profile', 'jellyfin' }

    if (!(Test-Path -LiteralPath .env)) {
        $bytes = New-Object byte[] 24
        $random = [System.Security.Cryptography.RandomNumberGenerator]::Create()
        try { $random.GetBytes($bytes) } finally { $random.Dispose() }
        $password = [BitConverter]::ToString($bytes).Replace('-', '').ToLowerInvariant()
        $settings = [IO.File]::ReadAllText((Resolve-Path .env.example).Path)
        $settings = $settings -replace '(?m)^TRANSMISSION_RPC_PASSWORD=change-me', "TRANSMISSION_RPC_PASSWORD=$password"
        $newFile = [IO.File]::Open((Join-Path (Get-Location) '.env'), [IO.FileMode]::CreateNew)
        try {
            $encoded = [Text.Encoding]::UTF8.GetBytes($settings)
            $newFile.Write($encoded, 0, $encoded.Length)
        } finally { $newFile.Dispose() }
    }

    $config = docker compose @profiles config --format json
    if ($LASTEXITCODE -ne 0) { throw 'Compose configuration could not be resolved' }
    $services = ($config | ConvertFrom-Json).services
    $app = $services.'media-importer'
    if ($app.environment.TRANSMISSION_RPC_PASSWORD -eq 'change-me') {
        throw 'Set TRANSMISSION_RPC_PASSWORD in .env before starting'
    }
    $media = ($app.volumes | Where-Object target -eq /media).source
    if (!$media -or $media -eq [IO.Path]::GetPathRoot($media)) {
        throw 'Set MEDIA_ROOT to a media directory below the drive root'
    }
    foreach ($directory in @('downloads/incomplete', 'downloads/completed', 'movies', 'shows')) {
        [void][IO.Directory]::CreateDirectory((Join-Path $media $directory))
    }
    foreach ($binding in @($app.volumes) + @($services.transmission.volumes) + @($services.jellyfin.volumes)) {
        if ($binding.target -in @('/data', '/config', '/cache')) {
            [void][IO.Directory]::CreateDirectory($binding.source)
        }
    }
    Write-Output "Media root: $media"
    foreach ($name in @('web', 'jellyfin')) {
        foreach ($port in $services.$name.ports) {
            $bindAddress = if ($port.host_ip) { $port.host_ip } else { '127.0.0.1' }
            Write-Output "$name http://${bindAddress}:$($port.published)"
        }
    }

    if ($Up) {
        docker compose @profiles build
        if ($LASTEXITCODE -ne 0) { throw 'Build failed' }
        docker compose @profiles run --rm --no-deps --entrypoint sh media-importer /app/check-storage.sh
        if ($LASTEXITCODE -ne 0) { throw 'The importer could not write to its storage' }
        docker compose @profiles up -d --wait --wait-timeout 240
        if ($LASTEXITCODE -ne 0) { throw 'The stack did not start successfully' }
    }
} finally {
    Pop-Location
}
