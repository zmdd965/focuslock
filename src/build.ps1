# Build APK: aapt2 -> javac -> d8 -> package -> zipalign -> apksigner
# NOTE: keep this project on an ASCII-only path; aapt2 fails on non-ASCII dirs.
$ErrorActionPreference = "Stop"
$PROJ = $PSScriptRoot
$OUT = "$PROJ\build"
$SDK = if ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT } elseif ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { "E:\android-sdk" }
$BT = "$SDK\build-tools\34.0.0"
$AJAR = "$SDK\platforms\android-34\android.jar"
if (-not $env:JAVA_HOME) {
    $env:JAVA_HOME = if (Test-Path "C:\Program Files\Java\jdk-17") { "C:\Program Files\Java\jdk-17" } else { "C:\Program Files\Android\Android Studio\jbr" }
}
$JAVA_HOME = $env:JAVA_HOME
$env:PATH = "$JAVA_HOME\bin;$env:PATH"

foreach ($required in @("$BT\aapt2.exe", "$BT\d8.bat", "$BT\zipalign.exe", "$BT\apksigner.bat", $AJAR, "$JAVA_HOME\bin\javac.exe", "$JAVA_HOME\bin\jar.exe")) {
    if (-not (Test-Path $required)) { throw "Required build tool not found: $required" }
}

Remove-Item $OUT -Recurse -Force -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force -Path "$OUT\gen", "$OUT\classes", "$OUT\dex" | Out-Null

Write-Host "[1/6] aapt2 compile"
& "$BT\aapt2.exe" compile --dir "$PROJ\res" -o "$OUT\res.zip"
if ($LASTEXITCODE -ne 0) { throw "aapt2 compile failed" }

Write-Host "[2/6] aapt2 link"
& "$BT\aapt2.exe" link -o "$OUT\base.apk" -I $AJAR --manifest "$PROJ\AndroidManifest.xml" `
    -R "$OUT\res.zip" --java "$OUT\gen" --min-sdk-version 26 --target-sdk-version 34 --auto-add-overlay
if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed" }

Write-Host "[3/6] javac"
$srcs = Get-ChildItem "$PROJ\src" -Recurse -Filter *.java | ForEach-Object { $_.FullName }
$gens = Get-ChildItem "$OUT\gen" -Recurse -Filter *.java | ForEach-Object { $_.FullName }
& "$JAVA_HOME\bin\javac.exe" -encoding UTF-8 -nowarn `
    -classpath $AJAR -d "$OUT\classes" ($srcs + $gens)
if ($LASTEXITCODE -ne 0) { throw "javac failed" }

Write-Host "[4/6] d8"
$classes = Get-ChildItem "$OUT\classes" -Recurse -Filter *.class | ForEach-Object { $_.FullName }
& "$BT\d8.bat" --lib $AJAR --min-api 26 --output "$OUT\dex" $classes
if ($LASTEXITCODE -ne 0) { throw "d8 failed" }

Write-Host "[5/6] package dex"
Copy-Item "$OUT\base.apk" "$OUT\unsigned.apk" -Force
& "$JAVA_HOME\bin\jar.exe" --update --file "$OUT\unsigned.apk" -C "$OUT\dex" classes.dex
if ($LASTEXITCODE -ne 0) { throw "jar failed" }

Write-Host "[6/6] align + sign"
& "$BT\zipalign.exe" -f 4 "$OUT\unsigned.apk" "$OUT\aligned.apk"
if ($LASTEXITCODE -ne 0) { throw "zipalign failed" }

$ks = "$PROJ\debug.keystore"
if (-not (Test-Path $ks)) {
    & "$JAVA_HOME\bin\keytool.exe" -genkeypair -v -keystore $ks -storepass android -keypass android `
        -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 `
        -dname "CN=Android Debug,O=Android,C=US" | Out-Null
}

& "$BT\apksigner.bat" sign --ks $ks --ks-pass pass:android --key-pass pass:android `
    --v1-signing-enabled true --v2-signing-enabled true `
    --out "$OUT\focuslock.apk" "$OUT\aligned.apk"
if ($LASTEXITCODE -ne 0) { throw "sign failed" }

& "$BT\apksigner.bat" verify "$OUT\focuslock.apk"

Write-Host ""
Write-Host ("APK: " + $OUT + "\focuslock.apk")
Write-Host ("Size: " + [math]::Round((Get-Item "$OUT\focuslock.apk").Length / 1KB, 1) + " KB")
