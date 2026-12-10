# Veehicee Remote Assist — Android companion starter

This is a native Android project foundation, not a finished remote-control client.

## Included
- Native Android app shell branded Veehicee.
- Android system MediaProjection consent prompt.
- Foreground media-projection service with a persistent notification and Stop action.
- Local virtual-display capture through ImageReader; captured frames are immediately closed and are not recorded or transmitted.
- Explicitly declared optional Accessibility Service permission, currently inert.

## Not included yet
- WebRTC Android SDK and authenticated signalling integration.
- Session pairing/token exchange with Apps Script.
- Actual video frame capture/transport.
- Remote tap, swipe, text or keyboard commands.
- Device pairing, TURN credentials, abuse controls, or release signing.

The app intentionally does not transmit, record, or remotely control anything yet. The MediaProjection grant is acquired only after the device owner approves Android's system prompt. Accessibility is not used to execute remote commands.

## Build
Open the `android/` folder in Android Studio (Giraffe or newer) with JDK 17 and Android SDK 35. Sync Gradle and build the debug APK. No Gradle wrapper is included in this initial source commit.

## Safety requirements before enabling remote control
Implement authenticated WebRTC data channels, one-time session approval, visible session identity, command allow-lists, foreground notification, emergency stop, session expiry, and a security review. Never enable unattended access by default.
