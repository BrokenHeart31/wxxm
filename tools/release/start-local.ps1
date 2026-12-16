param([string]$Site = $PSScriptRoot)
$ErrorActionPreference = 'Stop'
$Site = (Resolve-Path -LiteralPath $Site).Path
$logs = Join-Path $Site 'logs'
$env:DEEPSEEK_API_KEY = $null
$env:WXXM_WEB_PORT = '15416'
$env:WXXM_API_PORT = '18216'

function Test-LocalPort([int]$Port) {
    $client = [Net.Sockets.TcpClient]::new()
    try { $client.Connect('127.0.0.1', $Port); return $true }
    catch { return $false }
    finally { $client.Dispose() }
}
function Start-Component($Name, $Exe, $Params, $Port) {
    $record = Join-Path $logs "$Name.pid"
    if (Test-LocalPort $Port) {
        if ($Name -eq 'mysql') {
            # MySQL for Windows can put a monitor between the launcher and listening process.
            $serverPid = Join-Path $Site ("db/" + $env:COMPUTERNAME + ".pid")
            if (Test-Path -LiteralPath $serverPid) { $record = $serverPid }
        }
        if (Test-Path -LiteralPath $record) {
            $known = [int](Get-Content -LiteralPath $record)
            if (netstat -ano | Select-String "127\.0\.0\.1:$Port\s+.*LISTENING\s+$known$") { return }
        }
        throw "Another service occupies $Port"
    }
    $process = Start-Process -WindowStyle Hidden -FilePath $Exe -ArgumentList $Params -PassThru `
        -WorkingDirectory "$Site/server" -RedirectStandardOutput "$logs/$Name.out" -RedirectStandardError "$logs/$Name.err"
    $process.Id | Set-Content -LiteralPath $record
    for ($i=0; $i -lt 100; $i++) {
        if ($process.HasExited) { throw "$Name stopped. See $logs" }
        if (Test-LocalPort $Port) { return }
        Start-Sleep -Milliseconds 800
    }
    throw "$Name did not start on $Port"
}
foreach ($file in 'db/auto.cnf','private/runtime.env','server/wxxm.jar','server/web.mjs','server/AttachmentScan.exe','web/index.html') {
    if (!(Test-Path -LiteralPath "$Site/$file")) { throw "Missing $file" }
}
$mysql = 'D:/lims-tools/mysql-8.0.44-winx64/bin/mysqld.exe'
$java = 'D:/lims-tools/jdk-21.0.12.1+1/bin/java.exe'
$node = (Get-Command node.exe).Source
Start-Component 'mysql' $mysql @('--no-defaults', "--datadir=`"$Site/db`"", '--bind-address=127.0.0.1', '--port=13386', '--mysqlx=OFF', '--max-connections=60', '--innodb-buffer-pool-size=128M', '--console') 13386
$env:WXXM_DB_PORT='13386'
$env:WXXM_DB_HOST='127.0.0.1'
$env:WXXM_DB_NAME='wxxm_service'
$env:WXXM_DB_USER='delivery_app'
$env:WXXM_ATTACHMENT_ROOT="$Site/attachments"
$env:WXXM_ATTACHMENT_SCAN_PROVIDER='windows'
$env:WXXM_SCAN_EXECUTABLE="$Site/server/AttachmentScan.exe"
$env:WXXM_KB_EMBEDDING_PROVIDER='ollama'
$env:WXXM_ASSISTANT_PROVIDER='ollama'
$env:WXXM_OLLAMA_URL='http://127.0.0.1:11434'
$env:WXXM_KB_EMBEDDING_MODEL='bge-m3'
$env:WXXM_ASSISTANT_MODEL='qwen3:4b-instruct'
try {
    Get-Content -LiteralPath "$Site/private/runtime.env" | ForEach-Object {
        $pair=$_ -split '=',2
        if ($pair[0] -in @('WXXM_SECRET_MASTER_KEY','WXXM_DB_PASSWORD','WXXM_JWT_SECRET')) {
            [Environment]::SetEnvironmentVariable($pair[0],$pair[1],'Process')
        }
    }
    # Check the application's own schema and grants before opening the browser.
    $client = Join-Path (Split-Path $mysql) 'mysql.exe'
    $previousPassword = $env:MYSQL_PWD
    try {
        $env:MYSQL_PWD = $env:WXXM_DB_PASSWORD
        $ready = & $client --no-defaults -h 127.0.0.1 -P 13386 -u delivery_app --connect-timeout=5 -N -B wxxm_service -e "SELECT EXISTS(SELECT 1 FROM sys_user WHERE status=1 AND deleted_at IS NULL) AND EXISTS(SELECT 1 FROM flyway_schema_history WHERE version='26' AND success=1)"
        if ($LASTEXITCODE -ne 0 -or $ready -ne '1') { throw 'Database not ready. Check delivery logs.' }
    } finally { $env:MYSQL_PWD = $previousPassword }
    Start-Component 'app' $java @('-Xmx700m','-jar','wxxm.jar','--server.address=127.0.0.1','--server.port=18216','--spring.profiles.active=prod','--wxxm.dev.provision.enabled=false','--wxxm.db.allowed-schemas=wxxm_service','--wxxm.knowledge.embedding.ollama.timeout-seconds=120') 18216
} finally {
    $env:WXXM_SECRET_MASTER_KEY=$null
    $env:WXXM_DB_PASSWORD=$null
    $env:WXXM_JWT_SECRET=$null
}
Start-Component 'web' $node @('web.mjs','../web') 15416
$http = [Net.WebClient]::new()
$http.Proxy = $null
try {
    $null = $http.DownloadString('http://127.0.0.1:15416/login')
    try {
        $null = $http.DownloadString('http://127.0.0.1:15416/api/auth/me')
        throw 'Unexpected anonymous response'
    } catch [Net.WebException] {
        if ([int]$_.Exception.Response.StatusCode -ne 401) { throw }
    }
} finally { $http.Dispose() }
Write-Output 'http://127.0.0.1:15416/login'
