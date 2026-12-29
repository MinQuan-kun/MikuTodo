param(
    [string] $Sdk = $env:ANDROID_HOME,
    [string] $BuildTools = (Join-Path $Sdk 'build-tools/36.0.0'),
    [string] $Platform = (Join-Path $Sdk 'platforms/android-36/android.jar'),
    [string] $KeyDir = "$env:LOCALAPPDATA/TodoApp/AndroidSigning",
    [switch] $ReuseFixtures
)
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $true
$tools = (Resolve-Path $BuildTools).Path
$android = (Resolve-Path $Platform).Path
$root = (Resolve-Path "$PSScriptRoot/../..").Path
$previous = Get-ChildItem "$root/target/android" -Directory -Filter 'tests-*' | Sort-Object LastWriteTime -Descending | Select-Object -First 1
$work = New-Item -ItemType Directory "$root/target/android/tests-$([guid]::NewGuid())"
New-Item -ItemType Directory "$work/assets", "$work/classes" | Out-Null
$sdkArgs = @{ Sdk = $Sdk; BuildTools = $tools; Platform = $android; KeyDir = $KeyDir }

# A newer APK, signed with the actual app key, is used only as an installation fixture.
if ($ReuseFixtures) {
    Copy-Item "$previous/assets/*.apk" "$work/assets"
} else {
$manifest = (Get-Content "$PSScriptRoot/AndroidManifest.xml" -Raw).Replace('versionCode="30103"', 'versionCode="30104"').Replace('versionName="3.1.3"', 'versionName="3.1.4"')
Set-Content "$work/fixture.xml" $manifest -Encoding utf8
& "$PSScriptRoot/build.ps1" @sdkArgs -Manifest "$work/fixture.xml" -Sign
Copy-Item "$root/target/android/TodoApp_3.1.4_android.apk" "$work/assets/future.apk"
& keytool -genkeypair -keystore "$work/test.p12" -storetype PKCS12 -storepass only-a-test-fixture `
    -alias wrong -keyalg RSA -keysize 2048 -validity 30 -dname 'CN=Intentionally different test signer'
& java -jar "$tools/lib/apksigner.jar" sign --ks "$work/test.p12" --ks-pass pass:only-a-test-fixture `
    --v4-signing-enabled false --out "$work/assets/wrong-signer.apk" "$work/assets/future.apk"
& curl.exe -fLsS --retry 2 'https://github.com/MinQuan-kun/MikuTodo/releases/download/android-v3.1.2/TodoApp_3.1.2_android.apk' -o "$work/assets/old.apk"
if ((Get-FileHash "$work/assets/old.apk").Hash -ne 'FD1EFD7CE7A2FDB825E28BF02A1E06F970DAE3CD158260EC5EEADC1C42A578C1') {
    throw 'Unexpected original Android release'
}
& "$PSScriptRoot/build.ps1" @sdkArgs -Sign
}
& "$tools/aapt2" link -I $android --manifest "$PSScriptRoot/tests/AndroidManifest.xml" -A "$work/assets" -o "$work/tests.apk"
& javac -encoding UTF-8 --release 8 -classpath "$android$([IO.Path]::PathSeparator)$root/target/android/app-classes.jar" `
    -d "$work/classes" @(Get-ChildItem "$PSScriptRoot/tests/*.java" | ForEach-Object FullName)
& jar cf "$work/tests.jar" -C "$work/classes" .
& java -cp "$tools/lib/d8.jar" com.android.tools.r8.D8 --release --min-api 26 --lib $android `
    --classpath "$root/target/android/app-classes.jar" --output $work.FullName "$work/tests.jar"
& jar u0f "$work/tests.apk" -C $work.FullName classes.dex
& "$tools/zipalign" -p 4 "$work/tests.apk" "$work/aligned.apk"
$secret = Import-Clixml "$KeyDir/password.xml"
try {
    $env:TODOAPP_ANDROID_STORE_PASS = [Net.NetworkCredential]::new('', $secret).Password
    & java -jar "$tools/lib/apksigner.jar" sign --ks "$KeyDir/release.p12" --ks-key-alias todoapp `
        --ks-pass env:TODOAPP_ANDROID_STORE_PASS --v4-signing-enabled false `
        --out "$root/target/android/update-tests.apk" "$work/aligned.apk"
} finally {
    Remove-Item Env:TODOAPP_ANDROID_STORE_PASS -ErrorAction SilentlyContinue
}
& java -jar "$tools/lib/apksigner.jar" verify "$root/target/android/update-tests.apk"
