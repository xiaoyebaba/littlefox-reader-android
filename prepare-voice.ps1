# Pinned build dependencies. Models are bundled into the APK, with no runtime download.
function Get-VoiceDependency($path, $url, $sha256) {
    if (!(Test-Path $path) -or (Get-FileHash $path -Algorithm SHA256).Hash -ne $sha256) {
        & curl.exe --fail --location --retry 3 --silent --show-error --output "$path.part" $url
        if ($LASTEXITCODE -or (Get-FileHash "$path.part" -Algorithm SHA256).Hash -ne $sha256) {
            throw "Offline voice dependency could not be verified: $path"
        }
        Move-Item -LiteralPath "$path.part" -Destination $path -Force
    }
}

Get-VoiceDependency build/sherpa.aar 'https://github.com/k2-fsa/sherpa-onnx/releases/download/v1.12.20/sherpa-onnx-1.12.20.aar' 'E3905B1258B577D8D374DB798618602CEAAFF5805CBF9B356AB25267CD98144D'
Get-VoiceDependency build/kotlin-stdlib.jar 'https://repo.maven.apache.org/maven2/org/jetbrains/kotlin/kotlin-stdlib/1.9.25/kotlin-stdlib-1.9.25.jar' 'F9CDCDBFF1F5DE85380AE526977E683726C2AA42DB1ED6E6E50AE89E496E95FD'
Get-VoiceDependency build/ljspeech.tar.bz2 'https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-en_US-ljspeech-medium.tar.bz2' '3DFB4B759D8BE032A4903A9538D128B0FDA2A06AB1DE6CBC2D93A97E2DD83DBA'

$voiceJar = 'build/sherpa/classes.jar'
$kotlinJar = 'build/kotlin-stdlib.jar'
$voiceAssets = 'build/voice-assets'
$model = "$voiceAssets/offline-voice"
New-Item -Force -ItemType Directory build/sherpa,$model | Out-Null
& tar -xf build/sherpa.aar -C build/sherpa
& tar -xf build/ljspeech.tar.bz2 -C $model --strip-components 1
foreach ($abi in 'arm64-v8a','armeabi-v7a') {
    $destination = "build/voice-native/lib/$abi"
    New-Item -Force -ItemType Directory $destination | Out-Null
    foreach ($library in 'libsherpa-onnx-jni.so','libonnxruntime.so') {
        Copy-Item -LiteralPath "build/sherpa/jni/$abi/$library" -Destination $destination -Force
    }
}
