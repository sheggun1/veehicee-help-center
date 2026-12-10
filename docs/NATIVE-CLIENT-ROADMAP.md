# Veehicee Remote Assist — native implementation status

## Product target
A consent-first support product. The device owner joins a temporary session, approves screen capture locally, sees a persistent sharing indicator, and can stop immediately.

## Implemented in source
- Apps Script session-token authentication plus short-lived, opposite-participant SDP/ICE relay.
- Browser host receives a native guest offer, answers it, applies ICE candidates, and displays the remote video.
- Session responses provide STUN plus optional TURN configuration.
- Browser workspace has a view-only default and an explicit operator-side request toggle for remote tap/swipe/text messages.
- Android joins by code, requests Android's MediaProjection consent, captures with the WebRTC screen capturer, sends video peer-to-peer, and polls the authenticated signalling API.
- Android optional AccessibilityService requires a separate Android Settings permission and a separate per-session in-app opt-in. It accepts bounded tap/swipe/text commands, checks timestamps, rejects secure system surfaces and password fields, and is disabled on stop/expiry.
- Windows joins by code after local consent, captures the desktop and encodes VP8, sends WebRTC video, and uses the same authenticated SDP/ICE relay.
- Windows remote mouse/text input is separately enabled by the local user. It rejects non-default secure desktops, known credential processes, and UI Automation password fields. A visible session banner and emergency stop are included.

## Still required before release
- Successful Android and Windows CI builds and manual testing on real hardware.
- Validate Apps Script POST redirects/CORS against the deployed Web App and GitHub Pages origin.
- Test Android versions, orientation changes, permission revocation, screen lock, accessibility opt-in and emergency stop.
- Test Windows multiple monitors, display changes, UAC secure desktop, sleep/resume and emergency stop.
- Configure a real TURN provider with time-limited credentials. The code supports TURN, but no TURN server or credentials have been provisioned.
- Add signalling quotas, abuse monitoring, stronger identity/pairing, session revocation, audit retention controls and a production security review.
- Review performance and encoding quality. The Windows VP8 endpoint is a starter implementation and needs profiling.

## Security boundaries
- No unattended access by default.
- Device owner must approve capture in the OS and separately opt in to remote input.
- Remote input is limited to tap, swipe and text insertion; no arbitrary shell, process launch, privilege escalation, or secure-desktop control.
- Apps Script carries only session metadata, files and short-lived SDP/ICE messages. Screen video/audio stays on WebRTC.
- TURN relay is necessary for reliable operation across restrictive NATs; public STUN alone is not sufficient.

The source implementation is not yet a production release. Build and device/network verification are release gates, not assumptions.
