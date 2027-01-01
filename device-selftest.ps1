param(
    [ValidateSet("all", "core", "linux", "image", "ffmpeg")]
    [string]$Suite = "all",
    [string]$InputPath = "",
    [string]$Adb = "D:\Android\Sdk\platform-tools\adb.exe",
    [string]$Serial = ""
)

$ErrorActionPreference = "Stop"
if (-not $Serial) { throw "请用 -Serial 指定设备序列号（adb devices 查看）" }

# Wake the app first: MIUI's Greezer can skip broadcasts to a frozen cached process.
$ErrorActionPreference = "Continue"
& $Adb -s $Serial shell am start -n com.phonepilot.android/.ui.MainActivity 2>$null | Out-Null
$ErrorActionPreference = "Stop"
Start-Sleep -Milliseconds 900

$broadcast = @(
    "-s", $Serial, "shell", "am", "broadcast", "--receiver-foreground",
    "-n", "com.phonepilot.android/.selftest.AdbTestReceiver",
    "-a", "com.phonepilot.android.action.SELF_TEST",
    "--es", "suite", $Suite
)
if ($InputPath) { $broadcast += @("--es", "input", $InputPath) }

& $Adb @broadcast
Start-Sleep -Milliseconds 800
& $Adb -s $Serial shell cat /sdcard/Download/PhonePilot-selftest.txt
