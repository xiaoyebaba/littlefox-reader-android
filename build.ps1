$ErrorActionPreference='Stop'
$PSNativeCommandUseErrorActionPreference=$true
$jdk='build/jdk/jdk17.0.21_1/bin'
$tools='build/tools/android-15'
$platform='build/platform/android-35/android.jar'
. "$PSScriptRoot/prepare-voice.ps1"
$sources = @(Get-ChildItem android -Filter *.java -File | ForEach-Object FullName)
& "$jdk/javac.exe" -encoding UTF-8 --release 8 -classpath "$platform;$voiceJar;$kotlinJar" -d build/classes @sources
& "$jdk/jar.exe" cf build/classes.jar -C build/classes .
& "$jdk/java.exe" -cp "$tools/lib/d8.jar" com.android.tools.r8.D8 --min-api 26 --lib $platform --output build/dex build/classes.jar $voiceJar $kotlinJar
& "$tools/aapt2.exe" compile --dir android/res -o build/res.zip
& "$tools/aapt2.exe" link -o build/app.apk -I $platform --manifest android/AndroidManifest.xml -A web -A $voiceAssets build/res.zip
Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem
$packedApk = [System.IO.Compression.ZipFile]::Open((Join-Path $PSScriptRoot 'build/app.apk'), [System.IO.Compression.ZipArchiveMode]::Update)
try {
    $packaged = @{}
    foreach ($misnamed in @($packedApk.Entries | Where-Object { $_.FullName -match '\\' })) {
        $correctedName = $misnamed.FullName.Replace('\', '/')
        if ($correctedName -eq $misnamed.FullName) { throw "Invalid APK entry: $correctedName" }
        $corrected = $packedApk.CreateEntry($correctedName, [System.IO.Compression.CompressionLevel]::Optimal)
        $sourceEntry = $misnamed.Open()
        $entryOutput = $corrected.Open()
        try { $sourceEntry.CopyTo($entryOutput) } finally { $entryOutput.Dispose(); $sourceEntry.Dispose() }
        $misnamed.Delete()
    }
    foreach ($file in Get-ChildItem build/dex -Filter *.dex -File) {
        $entry = $packedApk.CreateEntry($file.Name, [System.IO.Compression.CompressionLevel]::Optimal)
        $sourceFile = [System.IO.File]::OpenRead($file.FullName)
        $entryOutput = $entry.Open()
        try { $sourceFile.CopyTo($entryOutput) } finally { $entryOutput.Dispose(); $sourceFile.Dispose() }
        $packaged[$file.Name] = $true
    }
    foreach ($abi in 'arm64-v8a','armeabi-v7a') {
        foreach ($library in 'libsherpa-onnx-jni.so','libonnxruntime.so') {
            $libraryPath = "lib/$abi/$library"
            $entry = $packedApk.CreateEntry($libraryPath, [System.IO.Compression.CompressionLevel]::NoCompression)
            $sourceFile = [System.IO.File]::OpenRead((Join-Path $PSScriptRoot "build/voice-native/$libraryPath"))
            $entryOutput = $entry.Open()
            try { $sourceFile.CopyTo($entryOutput) } finally { $entryOutput.Dispose(); $sourceFile.Dispose() }
            $packaged[$libraryPath] = $true
        }
    }
} finally { $packedApk.Dispose() }
$packedApk = [System.IO.Compression.ZipFile]::OpenRead((Join-Path $PSScriptRoot 'build/app.apk'))
try {
    $entryNames = @($packedApk.Entries | ForEach-Object FullName)
    if ($entryNames -contains '' -or $entryNames -contains $null -or @($entryNames | Where-Object { $_ -match '\\' }).Count -gt 0) {
        throw 'APK entries must use forward slashes.'
    }
    foreach ($required in @('classes.dex','assets/offline-voice/en_US-ljspeech-medium.onnx','assets/offline-voice/espeak-ng-data/en_dict','assets/native-ocr.js','lib/arm64-v8a/libonnxruntime.so','lib/arm64-v8a/libsherpa-onnx-jni.so','lib/armeabi-v7a/libonnxruntime.so','lib/armeabi-v7a/libsherpa-onnx-jni.so')) {
        if ($entryNames -notcontains $required) { throw "APK is missing required entry: $required" }
    }
} finally { $packedApk.Dispose() }
& "$tools/zipalign.exe" -f -P 16 4 build/app.apk build/aligned.apk
if(!(Test-Path build/demo.jks)) {
 & "$jdk/keytool.exe" -genkeypair -alias demo -keystore build/demo.jks -storepass android -keypass android -keyalg RSA -keysize 2048 -validity 10000 -dname 'CN=Little Fox Demo'
}
& "$jdk/java.exe" -jar "$tools/lib/apksigner.jar" sign --ks build/demo.jks --ks-pass pass:android --v4-signing-enabled false --out LittleFox.apk build/aligned.apk
& "$jdk/java.exe" -jar "$tools/lib/apksigner.jar" verify --verbose LittleFox.apk
$badging = @(& "$tools/aapt.exe" dump badging LittleFox.apk)
$badging | Select-Object -First 6
if ($badging[0] -notmatch "versionCode='([0-9]+)' versionName='([0-9]+\.[0-9]+\.[0-9]+)'") {
    throw 'The APK must have a numeric version code and a MAJOR.MINOR.PATCH version name.'
}
$updateInfo = [ordered]@{
    versionCode = [int]$Matches[1]
    versionName = $Matches[2]
    apkBytes = (Get-Item LittleFox.apk).Length
    sha256 = (Get-FileHash LittleFox.apk -Algorithm SHA256).Hash.ToLowerInvariant()
}
$updateInfo | ConvertTo-Json | Set-Content -Encoding Ascii build/update.json
Compress-Archive -Path web/* -DestinationPath LittleFox-Web.zip -Force
