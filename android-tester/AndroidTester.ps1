$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Windows.Forms
Add-Type -AssemblyName System.Drawing
[System.Windows.Forms.Application]::EnableVisualStyles()

$script:Root = Split-Path -Parent $MyInvocation.MyCommand.Path
$script:Adb = Join-Path $script:Root '..\build\platform-tools\platform-tools\adb.exe'
$script:Aapt = Join-Path $script:Root '..\build\tools\android-15\aapt.exe'
if (!(Test-Path $script:Adb)) {
    $sdk = if ($env:ANDROID_SDK_ROOT) {$env:ANDROID_SDK_ROOT} else {$env:ANDROID_HOME}
    if ($sdk -and (Test-Path (Join-Path $sdk 'platform-tools\adb.exe'))) {$script:Adb = Join-Path $sdk 'platform-tools\adb.exe'}
}
if (!(Test-Path $script:Adb)) { [System.Windows.Forms.MessageBox]::Show('找不到 adb.exe。请安装 Android Platform-Tools，或设置 ANDROID_SDK_ROOT。','Android APK 测试台') | Out-Null; exit 1 }

$form = New-Object System.Windows.Forms.Form
$form.Text = 'Android APK 测试台'
$form.Size = New-Object System.Drawing.Size(900,720)
$form.MinimumSize = New-Object System.Drawing.Size(760,600)
$form.StartPosition = 'CenterScreen'
$form.Font = New-Object System.Drawing.Font('Microsoft YaHei UI',9)
$form.BackColor = [System.Drawing.Color]::FromArgb(246,248,246)

function New-Label($text,$x,$y,$w=130) {
    $c = New-Object System.Windows.Forms.Label; $c.Text=$text; $c.Location=New-Object System.Drawing.Point($x,$y); $c.Size=New-Object System.Drawing.Size($w,28); $c.TextAlign='MiddleLeft'; return $c
}
function New-Button($text,$x,$y,$w=130) {
    $c = New-Object System.Windows.Forms.Button; $c.Text=$text; $c.Location=New-Object System.Drawing.Point($x,$y); $c.Size=New-Object System.Drawing.Size($w,34); return $c
}
function Add-Log($text) {
    $stamp = Get-Date -Format 'HH:mm:ss'
    $logBox.AppendText("[$stamp] $text`r`n")
}
function Get-DevicePrefix {
    $id = [string]$deviceBox.SelectedItem
    if (!$id) { throw '请先刷新并选择一台已授权的设备。' }
    return @('-s',$id)
}
function Invoke-Adb($adbArgs) {
    $prefix = Get-DevicePrefix
    $result = @(& $script:Adb @prefix @adbArgs 2>&1)
    if ($LASTEXITCODE -ne 0) { throw (($result | Out-String).Trim()) }
    return $result
}
function Refresh-Devices {
    $deviceBox.Items.Clear()
    $rows = @(& $script:Adb devices -l 2>&1)
    foreach ($row in $rows) { if ([string]$row -match '^([^\s]+)\s+device\b') { [void]$deviceBox.Items.Add($Matches[1]) } }
    if ($deviceBox.Items.Count -gt 0) {$deviceBox.SelectedIndex=0; Add-Log "发现 $($deviceBox.Items.Count) 台可用设备。"}
    else {Add-Log '没有检测到已授权设备。请开启 USB 调试并接受手机上的授权提示。'}
}

$deviceLabel=New-Label '设备' 18 18 60; $form.Controls.Add($deviceLabel)
$deviceBox=New-Object System.Windows.Forms.ComboBox; $deviceBox.Location=New-Object System.Drawing.Point(78,18); $deviceBox.Size=New-Object System.Drawing.Size(500,30); $deviceBox.DropDownStyle='DropDownList'; $form.Controls.Add($deviceBox)
$refreshButton=New-Button '刷新设备' 594 16 120; $form.Controls.Add($refreshButton)

$apkLabel=New-Label 'APK 文件' 18 62 60; $form.Controls.Add($apkLabel)
$apkBox=New-Object System.Windows.Forms.TextBox; $apkBox.Location=New-Object System.Drawing.Point(78,62); $apkBox.Size=New-Object System.Drawing.Size(600,28); $form.Controls.Add($apkBox)
$browseButton=New-Button '选择 APK…' 694 59 120; $form.Controls.Add($browseButton)

$packageLabel=New-Label '应用包名' 18 105 70; $form.Controls.Add($packageLabel)
$packageBox=New-Object System.Windows.Forms.TextBox; $packageBox.Location=New-Object System.Drawing.Point(96,105); $packageBox.Size=New-Object System.Drawing.Size(330,28); $form.Controls.Add($packageBox)
$installButton=New-Button '安装 / 更新 APK' 448 101 150; $form.Controls.Add($installButton)
$launchButton=New-Button '启动应用' 610 101 105; $form.Controls.Add($launchButton)
$stopButton=New-Button '停止应用' 727 101 105; $form.Controls.Add($stopButton)

$shotButton=New-Button '保存屏幕截图' 18 151 140; $form.Controls.Add($shotButton)
$logButton=New-Button '导出日志并检查崩溃' 174 151 190; $form.Controls.Add($logButton)
$about=New-Label '动作记录与崩溃摘要' 18 199 260; $about.Font=New-Object System.Drawing.Font($form.Font,[System.Drawing.FontStyle]::Bold); $form.Controls.Add($about)
$logBox=New-Object System.Windows.Forms.TextBox; $logBox.Location=New-Object System.Drawing.Point(18,229); $logBox.Size=New-Object System.Drawing.Size(846,420); $logBox.Anchor='Top,Bottom,Left,Right'; $logBox.Multiline=$true; $logBox.ScrollBars='Vertical'; $logBox.ReadOnly=$true; $logBox.BackColor=[System.Drawing.Color]::White; $logBox.Font=New-Object System.Drawing.Font('Consolas',9); $form.Controls.Add($logBox)

$refreshButton.Add_Click({try {Refresh-Devices} catch {Add-Log $_.Exception.Message}})
$browseButton.Add_Click({
    $dialog=New-Object System.Windows.Forms.OpenFileDialog; $dialog.Filter='Android package (*.apk)|*.apk'; $dialog.Title='选择待测 APK'
    if ($dialog.ShowDialog() -eq 'OK') {$apkBox.Text=$dialog.FileName
        if (Test-Path $script:Aapt) { $meta=@(& $script:Aapt dump badging $dialog.FileName 2>$null); foreach($line in $meta){if($line -match "^package: name='([^']+)'"){$packageBox.Text=$Matches[1];break}} }
        Add-Log "已选择 APK：$($dialog.SafeFileName)"
    }
})
$installButton.Add_Click({try {
    if (!(Test-Path $apkBox.Text)) {throw '请选择有效 APK 文件。'}
    $out=Invoke-Adb (@('install','-r','-t',$apkBox.Text)); Add-Log ($out -join ' ')
} catch {Add-Log "安装失败：$($_.Exception.Message)"}})
$launchButton.Add_Click({try {if(!$packageBox.Text){throw '请输入或从 APK 读取包名。'}; $out=Invoke-Adb (@('shell','monkey','-p',$packageBox.Text,'-c','android.intent.category.LAUNCHER','1')); Add-Log ($out -join ' ')} catch {Add-Log "启动失败：$($_.Exception.Message)"}})
$stopButton.Add_Click({try {if(!$packageBox.Text){throw '请输入应用包名。'}; $out=Invoke-Adb (@('shell','am','force-stop',$packageBox.Text)); Add-Log "已停止 $($packageBox.Text)"} catch {Add-Log "停止失败：$($_.Exception.Message)"}})
$shotButton.Add_Click({try {
    $dialog=New-Object System.Windows.Forms.SaveFileDialog; $dialog.Filter='PNG 图片 (*.png)|*.png'; $dialog.FileName=('screen-{0:yyyyMMdd-HHmmss}.png' -f (Get-Date))
    if($dialog.ShowDialog() -eq 'OK') {$remote='/sdcard/Download/android-tester-screen.png'; Invoke-Adb (@('shell','screencap','-p',$remote)) | Out-Null; Invoke-Adb (@('pull',$remote,$dialog.FileName)) | Out-Null; Add-Log "截图已保存：$($dialog.FileName)"}
} catch {Add-Log "截图失败：$($_.Exception.Message)"}})
$logButton.Add_Click({try {
    $dialog=New-Object System.Windows.Forms.SaveFileDialog; $dialog.Filter='日志文件 (*.txt)|*.txt'; $dialog.FileName=('logcat-{0:yyyyMMdd-HHmmss}.txt' -f (Get-Date))
    if($dialog.ShowDialog() -eq 'OK') {$lines=Invoke-Adb (@('logcat','-d','-v','time')); $lines | Set-Content -LiteralPath $dialog.FileName -Encoding UTF8; $matches=@($lines | Select-String -Pattern 'FATAL EXCEPTION|AndroidRuntime|am_crash|has died|Process: .+, PID:'); if($matches.Count){Add-Log "日志已导出。发现 $($matches.Count) 条疑似崩溃记录："; foreach($m in ($matches | Select-Object -First 15)){Add-Log ([string]$m.Line)}}else{Add-Log "日志已导出，未发现常见崩溃标记：$($dialog.FileName)"}}
} catch {Add-Log "日志导出失败：$($_.Exception.Message)"}})

$form.Add_Shown({Refresh-Devices; Add-Log "ADB：$script:Adb"})
[void]$form.ShowDialog()
