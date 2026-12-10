# Veehicee Remote Assist — Android companion

## Implemented source
- Join a six-character support code using the Apps Script guest-token endpoint.
- Android system MediaProjection consent prompt before capture.
- Foreground media-projection service with a persistent notification and Stop action.
- Native WebRTC screen capture and VP8/H264-capable Android video track transmission over peer-to-peer WebRTC.
- Authenticated SDP/ICE signalling via Apps Script polling; Apps Script does not carry video.
- Optional AccessibilityService for tap, swipe and text insertion.
- Accessibility permission must be enabled manually in Android Settings. Remote input then requires a separate per-session in-app opt-in.
- Input commands are time-bounded and limited to allow-listed actions. Secure Android system/permission surfaces and password fields are blocked.
- Local stop and session expiry revoke input opt-in, close WebRTC and end the backend session.

## Important limits
The Android source passed GitHub Actions build #35 and produced a debug APK artifact. It has not yet passed a physical-device or browser-to-device test and is not a production release APK. Validate MediaProjection lifecycle, screen rotation, app backgrounding, Android-version restrictions, video encoder compatibility and real-network TURN operation before release.

## Build
Open the `android/` folder in Android Studio with JDK 17 and Android SDK 35, sync Gradle and build the debug APK. The GitHub Actions workflow builds and uploads the debug APK artifact. See [successful build #35](https://github.com/sheggun1/veehicee-help-center/actions/runs/48626589149) and download the APK from its Artifacts section.
