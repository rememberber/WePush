$ErrorActionPreference = 'Stop'
if (-not $env:JAVA_HOME -or -not $env:SOURCE_DIRECTORY -or -not $env:OUTPUT_DIRECTORY) {
    throw 'JAVA_HOME, SOURCE_DIRECTORY and OUTPUT_DIRECTORY are required'
}
$work = Join-Path $env:RUNNER_TEMP ("wepush-next-runtime-" + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $work | Out-Null
try {
    $output = (New-Item -ItemType Directory -Force -Path $env:OUTPUT_DIRECTORY).FullName
    $arch = switch ($env:PROCESSOR_ARCHITECTURE) {
        'ARM64' { 'arm64' }
        'AMD64' { 'x64' }
        default { throw "Unsupported architecture: $env:PROCESSOR_ARCHITECTURE" }
    }
    $adoptiumArch = if ($arch -eq 'arm64') { 'aarch64' } else { 'x64' }
    $jmods = Join-Path $env:JAVA_HOME 'jmods'
    if (-not (Test-Path (Join-Path $jmods 'java.base.jmod'))) {
        $release = Get-Content (Join-Path $env:JAVA_HOME 'release') -Raw
        if ($release -notmatch '(?m)^IMPLEMENTOR_VERSION="Temurin-([^"]+)"') { throw 'Unable to read exact Temurin build version' }
        $encoded = [uri]::EscapeDataString($Matches[1])
        $archive = Join-Path $work 'jmods.zip'
        $extract = Join-Path $work 'jmods'
        Invoke-WebRequest -Uri "https://api.adoptium.net/v3/binary/version/jdk-$encoded/windows/$adoptiumArch/jmods/hotspot/normal/eclipse?project=jdk" -OutFile $archive -MaximumRetryCount 3
        Expand-Archive -LiteralPath $archive -DestinationPath $extract
        $jmod = Get-ChildItem $extract -Recurse -File -Filter 'java.base.jmod' | Select-Object -First 1
        if (-not $jmod) { throw 'Temurin module archive did not contain java.base.jmod' }
        $jmods = $jmod.Directory.FullName
    }
    if (-not (Test-Path (Join-Path $jmods 'java.base.jmod'))) { throw 'No JDK modules found' }
    Write-Host "Using $(@(Get-ChildItem $jmods -Filter '*.jmod' -File).Count) matching JDK modules"
    $archives = @(Get-ChildItem $env:SOURCE_DIRECTORY -Filter '*.zip' -File | Where-Object { $_.Name -match '^wepush-next-[0-9].*\.zip$' })
    if ($archives.Count -ne 1) { throw 'Expected exactly one slim ZIP archive' }
    $staging = Join-Path $work 'staging'
    Expand-Archive -LiteralPath $archives[0].FullName -DestinationPath $staging
    $roots = @(Get-ChildItem $staging -Directory | Where-Object { $_.Name -like 'wepush-next-*' })
    if ($roots.Count -ne 1) { throw 'Expected exactly one distribution root' }
    $root = $roots[0]
    if (-not (Test-Path (Join-Path $root.FullName 'lib/wepush-next-service.jar'))) { throw 'Service JAR is missing' }
    & "$env:JAVA_HOME\bin\jlink.exe" --module-path $jmods --add-modules ALL-MODULE-PATH --strip-debug --no-header-files --no-man-pages --compress=2 --output "$($root.FullName)/runtime"
    if ($LASTEXITCODE -ne 0) { throw "jlink failed: $LASTEXITCODE" }
    & "$($root.FullName)/runtime/bin/java.exe" -version
    if ($LASTEXITCODE -ne 0) { throw "Bundled java failed: $LASTEXITCODE" }
    Compress-Archive -LiteralPath $root.FullName -DestinationPath (Join-Path $output "$($root.Name)-windows-$arch.zip")
} finally {
    Remove-Item -LiteralPath $work -Recurse -Force
}
