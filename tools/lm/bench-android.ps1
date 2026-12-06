# Micro-benchmark du modèle neuronal sur un téléphone Android branché en USB (débogage USB activé).
# Aucune application n'est installée : le code est exécuté par `app_process` depuis /data/local/tmp.
# Usage (depuis la racine du dépôt) : powershell -ExecutionPolicy Bypass -File tools/lm/bench-android.ps1
$ErrorActionPreference = "Stop"
# Emplacement du SDK : local.properties (sdk.dir), puis ANDROID_HOME, ANDROID_SDK_ROOT, puis le dossier par défaut.
$sdk = $null
if (Test-Path "local.properties") {
    $line = Select-String -Path "local.properties" -Pattern '^sdk\.dir=(.+)$' | Select-Object -First 1
    if ($line) { $sdk = ($line.Matches[0].Groups[1].Value -replace '\\', '\' -replace '\:', ':') }
}
foreach ($candidate in @($sdk, $env:ANDROID_HOME, $env:ANDROID_SDK_ROOT, (Join-Path $env:LOCALAPPDATA "Android\Sdk"))) {
    if ($candidate -and (Test-Path (Join-Path $candidate "platform-tools"))) { $sdk = $candidate; break }
}
if (-not $sdk -or -not (Test-Path (Join-Path $sdk "platform-tools"))) { throw "SDK Android introuvable : renseigner sdk.dir dans local.properties ou ANDROID_HOME." }
$adb = Join-Path $sdk "platform-tools\adb.exe"
$buildTools = Get-ChildItem (Join-Path $sdk "build-tools") -ErrorAction SilentlyContinue | Sort-Object { [version]($_.Name -replace '[^\d.].*$', '') } | Select-Object -Last 1
if (-not $buildTools) { throw "build-tools introuvables dans $sdk (installer 'Android SDK Build-Tools' par Android Studio)." }
$d8 = Join-Path $buildTools.FullName "d8.bat"
$platformJar = Get-ChildItem (Join-Path $sdk "platforms") -Filter android.jar -Recurse -ErrorAction SilentlyContinue | Select-Object -Last 1
Write-Host "SDK : $sdk (build-tools $($buildTools.Name), android.jar : $(if ($platformJar) { $platformJar.FullName } else { 'absent' }))"
$out = "tools\build\lm-benchmark"
$remote = "/data/local/tmp/lmbench"

if (-not (Test-Path "tools\lm\data\model\fr.nglm")) { throw "Modèle absent : lancer tools/lm/train.py (voir tools/lm/README.md)." }
.\gradlew.bat :tools:lmBenchmarkJar :tools:exportLmTrace --console=plain
$lib = if ($platformJar) { @("--lib", $platformJar.FullName) } else { @() }
& $d8 --release --min-api 26 @lib --output "$out\lm-benchmark-dex.zip" "$out\lm-benchmark-classes.jar"

& $adb devices
$model = (& $adb shell getprop ro.product.model).Trim()
$soc = (& $adb shell getprop ro.soc.model).Trim()
Write-Host "Téléphone : $model ($soc)"
& $adb shell "mkdir -p $remote && rm -f $remote/*"
& $adb push "$out\lm-benchmark-dex.zip" "$remote/bench.zip"
& $adb push "tools\lm\data\model\fr.nglm" "$remote/fr.nglm"
& $adb push "tools\lm\data\bench\trace.txt" "$remote/trace.txt"
# Android 14 refuse de charger du code dans un fichier modifiable.
& $adb shell "chmod 444 $remote/bench.zip"
$result = & $adb shell "CLASSPATH=$remote/bench.zip app_process /system/bin nextglyph.tools.lm.LmBenchmarkKt $remote/fr.nglm $remote/trace.txt 5"
$result
$file = "tools\lm\data\bench\result-$($model -replace '\W','_').txt"
@("Téléphone : $model ($soc)") + $result | Set-Content -Encoding utf8 $file
Write-Host "Résultat enregistré dans $file"
