# End-to-end check of a built Barf Suite on Windows, as the Windows app workflow
# runs it: the app starts with a new project, the proxy carries HTTP and HTTPS,
# a scan through the REST API crawls with the browser and finds a reflected XSS
# in a small local target, and when the app is killed the engine and every
# browser it started go with it.
#
# It turns on the REST API (loopback, no key) in this user's settings, so it is
# meant for a throwaway machine such as a CI runner. The target and the REST API
# each take a free port picked when the test starts; the proxy keeps the app's
# default 8080, so that port must be free. Usage:
#   powershell -ExecutionPolicy Bypass -File tools\smoke-test-windows.ps1 [path\to\BarfSuite]
param([string]$App = (Join-Path (Split-Path -Parent $PSScriptRoot) 'build\windows\BarfSuite'))
$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
$App = (Resolve-Path $App).Path
$Java = Join-Path $App 'runtime\bin\java.exe'
$Work = Join-Path ([IO.Path]::GetTempPath()) ("barfsuite-smoke-" + [Guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Force $Work | Out-Null
$target = $null
$TargetPort = $null

function Ok($what) { Write-Host "ok   $what" }
# Everything running from the app's folder, apart from this test's own target (it borrows the app's Java).
function Ours { Get-CimInstance Win32_Process | Where-Object { $_.ExecutablePath -and $_.ExecutablePath.StartsWith($App, [StringComparison]::OrdinalIgnoreCase) -and (-not $target -or $_.ProcessId -ne $target.Id) } }
function Cleanup {
    Ours | ForEach-Object { Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue }
    if ($target -and -not $target.HasExited) { Stop-Process -Id $target.Id -Force -ErrorAction SilentlyContinue }
    Start-Sleep -Seconds 1
    Remove-Item -Recurse -Force $Work -ErrorAction SilentlyContinue
}
function Fail($what) {
    Write-Host "FAIL: $what"
    if (Test-Path "$Work\app.log") { Write-Host "--- the app's own output"; Get-Content "$Work\app.log" -ErrorAction SilentlyContinue }
    Write-Host "--- listening ports"; netstat -ano | Select-String LISTENING | Out-Host
    Cleanup
    exit 1
}
function Code([string[]]$a) { $c = & curl.exe -s -o NUL -w '%{http_code}' @a 2>$null; if ($c) { $c } else { '000' } }

if (-not (Test-Path "$App\BarfSuite.exe")) { Write-Host "FAIL: no app at $App"; exit 1 }
if (-not (Test-Path "$App\app\browser\chrome-win\chrome.exe")) { Fail 'the bundled browser is missing' }
if (-not ((& "$App\app\browser\chromedriver.exe" --version) -match 'ChromeDriver')) { Fail 'the bundled driver does not run' }
Ok 'bundled browser and driver are there'

# The proxy listens on the app's default port, so nothing else may hold it:
# if another process does, the test below would drive that process instead
# of the app and could pass against a foreign server.
if (Get-NetTCPConnection -LocalPort 8080 -State Listen -ErrorAction SilentlyContinue) {
    Fail 'port 8080 is already in use; the test drives the app''s proxy on its default port, which must be free'
}

# A target with a reflected parameter and a link only JavaScript creates.
Set-Content -Encoding ascii "$Work\Target.java" @'
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
public class Target { public static void main(String[] a) throws Exception {
    Path log = Path.of(a[0]);
    HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    s.createContext("/", x -> {
        String path = x.getRequestURI().getPath(), q = "";
        String raw = x.getRequestURI().getQuery();
        if (raw != null) for (String p : raw.split("&")) if (p.startsWith("q=")) q = p.substring(2);
        Files.writeString(log, path + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        String body; int code = 200;
        if (path.equals("/")) body = "<html><body><a href=\"/search?q=hello\">search</a><div id=\"x\"></div>"
                + "<script>var a=document.createElement(\"a\");a.href=\"/js-only-page\";a.textContent=\"js\";"
                + "document.getElementById(\"x\").appendChild(a);</script></body></html>";
        else if (path.equals("/search")) body = "<html><body>Results for: " + q + "</body></html>";
        else if (path.equals("/js-only-page")) body = "<html><body>reached by script</body></html>";
        else { body = ""; code = 404; }
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        x.getResponseHeaders().set("Content-Type", "text/html");
        x.sendResponseHeaders(code, b.length == 0 ? -1 : b.length);
        if (b.length > 0) x.getResponseBody().write(b);
        x.close();
    });
    s.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
    s.start();
    Files.writeString(Path.of(a[1]), String.valueOf(s.getAddress().getPort()));
} }
'@
$target = Start-Process -PassThru -WindowStyle Hidden $Java -ArgumentList "`"$Work\Target.java`"", "`"$Work\target.log`"", "`"$Work\target.port`""
$up = $false
foreach ($i in 1..60) {
    if (Test-Path "$Work\target.port") {
        $TargetPort = (Get-Content "$Work\target.port").Trim()
        if ((Code @("http://127.0.0.1:$TargetPort/")) -eq '200') { $up = $true; break }
    }
    Start-Sleep -Seconds 1
}
if (-not $up) { Fail 'the test target did not start' }

# The REST port is the rest.url setting, so the app takes whatever free port
# the test picked; no fixed port to collide with.
$l = [System.Net.Sockets.TcpListener]::new([System.Net.IPAddress]::Loopback, 0)
$l.Start()
$RestPort = $l.LocalEndpoint.Port
$l.Stop()

Set-Content -Encoding ascii "$Work\Prefs.java" @'
public class Prefs { public static void main(String[] a) throws Exception {
    var p = java.util.prefs.Preferences.userRoot().node("barfsuite.v1");
    p.put("rest.running", "true"); p.put("rest.noKey", "true");
    p.put("rest.url", "http://127.0.0.1:" + a[0]); p.flush(); } }
'@
& $Java "$Work\Prefs.java" "$RestPort"

# A project on the command line skips the startup dialog.
Start-Process "$App\BarfSuite.exe" -ArgumentList "`"$Work\smoke.bsuite`"" -RedirectStandardOutput "$Work\app.log" -RedirectStandardError "$Work\app.err"
$Rest = "http://127.0.0.1:$RestPort/v0.1"
$up = $false
foreach ($i in 1..90) { if ((Code @("$Rest/")) -eq '200') { $up = $true; break }; Start-Sleep -Seconds 2 }
if (-not $up) { Fail 'the app did not start its REST API' }
Ok 'app started'

# The REST API answers before the window is built, and the proxy listener
# starts with the window, so wait for it rather than assume it is there.
$via = '000'
foreach ($i in 1..60) { $via = Code @('-x', 'http://127.0.0.1:8080', "http://127.0.0.1:$TargetPort/"); if ($via -eq '200') { break }; Start-Sleep -Seconds 1 }
if ($via -ne '200') { Fail "HTTP through the proxy (last answer: $via)" }
Ok 'HTTP through the proxy'

& curl.exe -fs -x http://127.0.0.1:8080 http://barfsuite/cert/der -o "$Work\ca.der"
& certutil.exe -encode "$Work\ca.der" "$Work\ca.pem" | Out-Null
# Windows' own curl looks up revocation for every certificate; the proxy's are local, with nowhere to ask.
if ((Code @('--ssl-no-revoke', '--cacert', "$Work\ca.pem", '-x', 'http://127.0.0.1:8080', 'https://example.com/')) -ne '200') { Fail 'HTTPS through the proxy, trusting its CA' }
Ok 'HTTPS through the proxy, trusting its CA'
if (-not ((& curl.exe -fs "$Rest/history?limit=50") -match 'https://example.com/')) { Fail 'history holds the HTTPS request' }
Ok 'history holds the requests'

Set-Content -Encoding ascii "$Work\scan.json" ('{"urls":["http://127.0.0.1:' + $TargetPort + '/"],"audit":true}')
& curl.exe -fs -X POST "$Rest/scan" -d "@$Work\scan.json" -o NUL
$status = ''
foreach ($i in 1..120) {
    $status = [string](& curl.exe -fs "$Rest/scan/1")
    if ($status -match '"succeeded"|"failed"') { break }
    Start-Sleep -Seconds 5
}
if ($status -notmatch '"succeeded"') { Fail ("scan did not finish: " + $status.Substring(0, [Math]::Min(300, $status.Length))) }
Ok 'scan finished'
if (-not ((& curl.exe -fs "$Rest/issues") -match 'Cross Site Scripting')) { Fail 'the reflected XSS was not reported' }
Ok 'reflected XSS found'
if (-not (Select-String -Quiet -Path "$Work\target.log" -Pattern '^/js-only-page')) { Fail 'the browser crawl did not reach the page only script links to' }
Ok 'browser crawl reached the script-only page'

# The engine runs on the app's own runtime, as a process of its own.
$engine = Ours | Where-Object { $_.Name -eq 'java.exe' }
if (-not $engine) { Fail 'no engine process found' }
Get-Process BarfSuite -ErrorAction SilentlyContinue | Stop-Process -Force
$left = $null
foreach ($i in 1..30) { $left = Ours; if (-not $left) { break }; Start-Sleep -Seconds 1 }
if ($left) { $left | Select-Object ProcessId, Name, CommandLine | Format-List | Out-Host; Fail 'processes outlived the app' }
Ok 'engine and browsers ended with the app'
Cleanup
Write-Host 'smoke test passed'
