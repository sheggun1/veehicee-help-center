# Veehicee Remote Assist — Windows companion

## Implemented source
- WPF session-code entry and explicit local screen-sharing consent.
- Joins the Apps Script session and obtains guest credentials.
- Captures the primary desktop and encodes VP8 frames.
- Sends video over WebRTC with authenticated Apps Script SDP/ICE signalling.
- Receives allow-listed tap, swipe and text input over the WebRTC data channel.
- Remote input is disabled by default and requires a separate local checkbox.
- A visible sharing banner and emergency Stop Sharing button are provided.
- Input injection is blocked outside the Default input desktop, for known credential/secure processes, and when UI Automation identifies a password field.

## Important limits
The Windows source passed GitHub Actions build #13 and produced a self-contained Windows x64 publish artifact. It has not yet passed a real device/network test. The VP8 capture/encode path needs performance profiling, and multi-monitor, high-DPI, display-change, sleep/resume and secure-desktop behavior need manual verification. The artifact is not code-signed or a production installer.

## Build
Open `windows/VeehiceeRemoteAssist.sln` in Visual Studio 2022 with the .NET 8 desktop workload, or run:

`dotnet build windows/VeehiceeRemoteAssist/VeehiceeRemoteAssist.csproj --configuration Release`

A GitHub Actions workflow builds and uploads the self-contained Windows x64 artifact. See [successful build #13](https://github.com/sheggun1/veehicee-help-center/actions/runs/48626705612) and download it from the run's Artifacts section.
