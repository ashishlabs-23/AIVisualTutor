# Installation & Developer Setup Guide

This guide walks you through setting up your development environment, building, running, and packaging **AI Visual Tutor** from source.

---

## 1. System Requirements

* **Operating System:** Windows 10 (Version 2004 / Build 19041 or later) or Windows 11 (64-bit).
* **Architecture:** `win-x64`
* **Shell:** PowerShell 5.1 or later

---

## Optional desktop exercises and local inference

**Excel (A4).** Use the installed Windows desktop edition of Excel, not Excel in a browser. Open one disposable, saved local `.xlsx` workbook in one Excel instance. Use a normal, unobstructed worksheet with no split/frozen panes and scroll to the top left. Each exercise reads the existing window through Windows PowerShell 5.1 and Excel COM. It does not open, activate, save or edit a workbook. If Excel or the required Windows interfaces are unavailable, no lesson evidence is inferred from OCR or the numeric result.

1. Add sample numbers to A1:A3 and select one cell on the intended sheet. In the tutor, click **Detect active app** and focus Excel within three seconds. Wait for the connection status.
2. Choose **Enter =SUM(A1:A3) in B1**, **Enter =AVERAGE(A1:A3) in B2** or **Enter =MAX(A1:A3) in B3**, then **Start Tutoring**. Return to Excel to see the projected cell when geometry is available. The highlight is suppressed for uncertain geometry, including a hidden or merged target, unsupported panes and background windows.
3. Enter the selected formula in its indicated cell, press Enter, reselect that cell and choose **Verify**. The exact formula, selection, window, workbook and worksheet must match. A displayed total is not sufficient. End the lesson before intentionally switching sheets and use detection again to establish a new binding.

See [A3/A4 validation](../validation/universal/a3-a4-windows.md) for the remaining live acceptance checks. Use the manual **Windows tutor validation** GitHub Actions workflow on its disposable runner. Do not run the legacy live Blender capture suite on a workstation with open work: its setup terminates Blender processes.

**Local inference (B2).** The stock desktop build needs no model. It does not automatically start a model server, discover weights or enable cloud fallback. [Developer assembly](B2_LOCAL_INFERENCE.md#desktop-startup) requires explicit injection and trusted readiness probes. Follow the [validation plan](B2_VALIDATION_PLAN.md) before enabling local inference in a deployment. Leave it disabled when no approved configuration exists.

## 2. Required Software & SDKs

Before building the project, ensure the following tools are installed on your workstation:

### A. Java Development Kit (JDK 17)
* **Version:** JDK 17 (64-bit).
* **Recommended Distributions:** [Microsoft Build of OpenJDK 17](https://learn.microsoft.com/en-us/java/openjdk/download) or [Eclipse Temurin 17](https://adoptium.net/temurin/releases/?version=17).
* **Environment Variable:** Set `JAVA_HOME` to your JDK 17 root directory and ensure `%JAVA_HOME%\bin` is in your `PATH`.
  ```powershell
  # Verify in PowerShell:
  java -version
  ```

### B. .NET SDK
* **Version:** .NET SDK 10 (or .NET SDK supporting `net10.0-windows10.0.19041.0`).
* The .NET SDK is used to compile the native `wgc-bridge` executable for Windows.Graphics.Capture.
  ```powershell
  # Verify in PowerShell:
  dotnet --version
  ```

### C. IDE (Recommended)
* **IntelliJ IDEA** (Community or Ultimate edition) with the Kotlin plugin (bundled by default).

---

## 3. Cloning & Opening the Project

1. Clone the repository to a local directory:
   ```powershell
   git clone <repository-url> AIVisualTutor
   cd AIVisualTutor
   ```
2. Open IntelliJ IDEA:
   * Select **File $\rightarrow$ Open...** and select the `AIVisualTutor` root folder (where `settings.gradle.kts` is located).
   * Allow Gradle to sync dependencies. If prompted for the Gradle JVM, point it to your JDK 17 installation.

---

## 4. Building & Running

The project includes the Gradle Wrapper (`gradlew.bat` for Windows, pinned to Gradle 8.9).

### Running Locally in Development Mode
To launch the Compose Desktop application directly:
```powershell
.\gradlew.bat run
```
*(Or in IntelliJ: Run the `composeApp [run]` Gradle task).*

### Running Unit Tests
To execute all deterministic unit tests across geometry, state, and bounds:
```powershell
.\gradlew.bat composeApp:test
```

### Packaging Standalone Windows Installers (.exe & .msi)
To build the complete standalone Windows distribution (including automated publishing and bundling of `wgc-bridge.exe`):
```powershell
.\gradlew.bat composeApp:packageDistributionForCurrentOS
```
The packaged installers will be generated in:
* **EXE Installer:** `composeApp/build/compose/binaries/main/exe/AIVisualTutor-1.0.0.exe`
* **MSI Installer:** `composeApp/build/compose/binaries/main/msi/AIVisualTutor-1.0.0.msi`

---

## 5. Building the Native WGC Bridge Independently (Optional)

Gradle automatically publishes and stages the bridge during packaging via `publishWgcBridge`. If you need to build the C# capture bridge manually:
```powershell
dotnet publish wgc-bridge/wgc-bridge.csproj -c Release -r win-x64 --self-contained true -p:PublishSingleFile=true -o wgc-bridge/bin/Release/net10.0-windows10.0.19041.0/win-x64/publish
```
The resulting executable will be placed at `wgc-bridge/bin/Release/net10.0-windows10.0.19041.0/win-x64/publish/wgc-bridge.exe`.
