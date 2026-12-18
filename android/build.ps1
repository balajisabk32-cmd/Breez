param(
    [string]$Tools = "$PSScriptRoot\..\.android-tools\verified\android-15",
    [string]$Platform = "$PSScriptRoot\..\.android-tools\verified\android-35\android.jar"
)
$ErrorActionPreference = 'Stop'
if (!$env:JAVA_HOME) { throw 'Set JAVA_HOME to a JDK 17 or 21 directory.' }
function Invoke-BuildStep {
    param([string]$Exe,[string[]]$Arguments)
    & $Exe @Arguments
    if ($LASTEXITCODE -ne 0) { throw "Build step failed: $Exe" }
}
$bin = Join-Path $env:JAVA_HOME 'bin'
$build = Join-Path $PSScriptRoot 'build'
$main = Join-Path $PSScriptRoot 'app\src\main'
$classes = Join-Path $build 'app-classes'
New-Item -ItemType Directory -Force $classes | Out-Null
$src = @(Get-ChildItem "$main\java\org\breez\ear\*.java" | ForEach-Object { $_.FullName })
Invoke-BuildStep "$bin\javac.exe" (@('-encoding','UTF-8','--release','8','-classpath',$Platform,'-d',$classes) + $src)
Invoke-BuildStep "$bin\jar.exe" @('cf',"$build\app.jar",'-C',$classes,'.')
Invoke-BuildStep "$bin\java.exe" @('-cp',"$Tools\lib\d8.jar",'com.android.tools.r8.D8','--min-api','26','--lib',$Platform,'--output',$build,"$build\app.jar")
Invoke-BuildStep "$Tools\aapt2.exe" @('link','--manifest',"$main\AndroidManifest.xml",'-I',$Platform,'-A',"$main\assets",'-o',"$build\unsigned.apk")
Invoke-BuildStep "$bin\jar.exe" @('uf',"$build\unsigned.apk",'-C',$build,'classes.dex')
Invoke-BuildStep "$Tools\zipalign.exe" @('-f','4',"$build\unsigned.apk","$build\aligned.apk")
$key = "$build\debug.jks"
if (!(Test-Path -LiteralPath $key)) {
    Invoke-BuildStep "$bin\keytool.exe" @('-genkeypair','-keystore',$key,'-storepass','android','-keypass','android','-alias','androiddebugkey','-keyalg','RSA','-keysize','2048','-validity','3650','-dname','CN=Android Debug,O=Breez,C=IN')
}
$apk = "$build\InhalerEarLab.apk"
Invoke-BuildStep "$bin\java.exe" @('-jar',"$Tools\lib\apksigner.jar",'sign','--ks',$key,'--ks-pass','pass:android','--out',$apk,"$build\aligned.apk")
Invoke-BuildStep "$bin\java.exe" @('-jar',"$Tools\lib\apksigner.jar",'verify','--verbose',$apk)
Get-Item -LiteralPath $apk
