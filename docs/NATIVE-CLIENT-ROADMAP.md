# Veehicee Remote Assist — Native client roadmap

## Product target
A consent-first remote support product: a support operator views and assists a remote device owner. The owner must initiate screen capture, see a persistent sharing indicator, and be able to stop immediately.

## Current browser stage
- Session creation/join and session-token validation through Apps Script.
- Peer-to-peer WebRTC screen stream and data-channel chat.
- The remote device owner initiates browser screen sharing; the operator receives the stream.
- Browser screen capture is desktop-only in the supported flow. Mobile browser restrictions prevent full Android screen capture and remote touch injection.

## Android companion (required for full phone support)
Build a native Android app rather than attempting to bypass browser restrictions:
1. Pair with a short-lived session and authenticate the device owner.
2. Start Android MediaProjection only after an explicit Android system consent prompt.
3. Run a foreground service with a persistent notification while screen capture is active.
4. Stream video over WebRTC to the operator; do not send media through Apps Script.
5. Offer an optional AccessibilityService for remote taps/swipes/text only after the owner explicitly enables it in Android Settings. Explain the permission, show every active session, and provide a prominent Stop control.
6. Default to view-only. Require a separate in-app opt-in before remote input is enabled.
7. Stop projection, close data channels, invalidate tokens, and clear session state when the owner stops or the session expires.

## Windows companion (required for full desktop control)
Build a signed desktop helper (e.g. .NET) that:
1. Shows a local consent dialog before joining a remote-control session.
2. Captures the desktop and streams via WebRTC.
3. Receives only allow-listed pointer/keyboard events over an authenticated data channel.
4. Displays an always-on-top session banner and local emergency stop.
5. Blocks secure desktop/UAC prompts, credential screens, and protected system surfaces.
6. Requires a fresh local approval for each session; no unattended access by default.

## Backend and production hardening
- Keep Apps Script for low-volume session metadata and audit events, not real-time media.
- Replace public PeerJS signalling with owned authenticated signalling before public production.
- Add TURN relay credentials, rate limits, abuse reporting, short session lifetimes, token rotation, and audit retention limits.
- Use per-device identities and explicit pairing for trusted devices.
- Keep uploaded files private and enforce type, size, quota, and malware-scanning policy.

## Release gates
- Test the current browser flow on two independent devices and different networks.
- Verify Apps Script CORS from the actual GitHub Pages origin and redeploy the latest Code.gs.
- Build and test Android on supported Android versions, including permission revocation and screen lock.
- Build and test Windows on supported Windows versions, including sleep, display changes, and emergency stop.
- Complete a security review before enabling remote input for general users.

This roadmap is a design and implementation checklist, not a claim that the native clients or production security controls already exist.
