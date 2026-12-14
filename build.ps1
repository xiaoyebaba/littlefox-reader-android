$ErrorActionPreference='Stop'
$PSNativeCommandUseErrorActionPreference=$true
$jdk='build/jdk/jdk17.0.21_1/bin'
$tools='build/tools/android-15'
$platform='build/platform/android-35/android.jar'
$sources = @(Get-ChildItem android -Filter *.java -File | ForEach-Object FullName)
& "$jdk/javac.exe" -encoding UTF-8 --release 8 -classpath $platform -d build/classes @sources
& "$jdk/jar.exe" cf build/classes.jar -C build/classes .
& "$jdk/java.exe" -cp "$tools/lib/d8.jar" com.android.tools.r8.D8 --min-api 26 --lib $platform --output build/dex build/classes.jar
& "$tools/aapt2.exe" compile --dir android/res -o build/res.zip
& "$tools/aapt2.exe" link -o build/app.apk -I $platform --manifest android/AndroidManifest.xml -A web build/res.zip
& "$jdk/jar.exe" uf build/app.apk -C build/dex classes.dex
& "$tools/zipalign.exe" -f 4 build/app.apk build/aligned.apk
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
