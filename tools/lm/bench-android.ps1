# Micro-benchmark du modèle neuronal sur un téléphone Android branché en USB (débogage USB activé).
# Aucune application n'est installée : le code est exécuté par `app_process` depuis /data/local/tmp.
# Usage (depuis la racine du dépôt) : powershell -ExecutionPolicy Bypass -File tools/lm/bench-android.ps1
$ErrorActionPreference = "Stop"
$sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { Join-Path $env:LOCALAPPDATA "Android\Sdk" }
$adb = Join-Path $sdk "platform-tools\adb.exe"
$d8 = Join-Path $sdk "build-tools\37.0.0\d8.bat"
$platform = Get-ChildItem (Join-Path $sdk "platforms") | Sort-Object Name | Select-Object -Last 1
$out = "tools\build\lm-benchmark"
$remote = "/data/local/tmp/lmbench"

if (-not (Test-Path "tools\lm\data\model\fr.nglm")) { throw "Modèle absent : lancer tools/lm/train.py (voir tools/lm/README.md)." }
.\gradlew.bat :tools:lmBenchmarkJar :tools:exportLmTrace --console=plain
& $d8 --release --min-api 26 --lib (Join-Path $platform.FullName "android.jar") --output "$out\lm-benchmark-dex.zip" "$out\lm-benchmark-classes.jar"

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
