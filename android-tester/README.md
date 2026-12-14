# Android APK Test Bench

A small Windows GUI for black-box testing Android APKs through ADB. It does not require changes to the app under test.

## Start

Run `run.bat`. Connect an Android phone with USB debugging enabled, or start an emulator, then press **Refresh devices**.

The tool uses `adb.exe` from the sibling project at `D:\app\build\platform-tools\platform-tools\adb.exe`. If that file is unavailable, it checks `ANDROID_SDK_ROOT` and `ANDROID_HOME`.

## Included actions

- Select an APK and install/update it on a chosen device
- Read the package name from APK metadata when the local Android build tools are available
- Launch and force-stop a package
- Save a device screenshot to the PC
- Export the device logcat buffer and flag common crash markers

## Requirements and limits

- Windows PowerShell 5.1 or later
- Android phone with Developer options and USB debugging enabled, or an Android emulator
- Accept the phone's USB debugging authorization prompt
- USB and wireless debugging are controlled by Android; the tool does not bypass them
- This first version runs manual smoke-test actions. It does not yet replay scripted tap/swipe scenarios or assert app-specific behavior.

Logs may contain private app and device data. Save and share them only when appropriate.
