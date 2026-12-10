# Veehicee Remote Assist — WebRTC signalling contract

## Session authority
Apps Script issues a distinct random session token to the host and guest. The server hashes tokens at rest and derives the sender role from the token hash. Clients cannot choose their own sender role or destination.

## Message API
All requests are HTTPS POST JSON with `Content-Type: text/plain;charset=utf-8`.

- `sendSignal`: `{action, sessionId, sessionToken, payload}`
- `pollSignals`: `{action, sessionId, sessionToken}`

The payload is SDP or ICE only. Maximum encoded payload is 48 KB. Messages route only to the opposite authenticated participant and expire after 120 seconds. A successful poll consumes messages addressed to the polling participant. The server caps pending messages per session.

## Offer/answer sequence
1. Device owner enters the support code and joins using `joinSession`.
2. Owner approves Android MediaProjection or Windows desktop capture locally.
3. Native guest creates a WebRTC peer connection with the authenticated `iceServers` list, adds a screen video track and creates an offer.
4. Guest sends `{type:"offer", description: localDescription}`.
5. Browser host polls, applies the offer, creates an answer and sends `{type:"answer", description: localDescription}`.
6. Guest polls and applies the answer.
7. Both sides exchange trickled ICE candidates as `{type:"candidate", candidate: candidate.toJSON()}`. Early candidates are queued until the remote description is set.
8. A WebRTC data channel carries control status and, only when the device owner separately opts in, allow-listed input messages.

Android and Windows guest-side WebRTC/signalling implementations are now present in source. The browser host answer path is implemented. These paths still require successful builds and actual device-to-device verification.

## ICE / TURN
Create/join responses return an ICE server list. Public STUN is a best-effort direct-connection aid only. Configure a real TURN provider using Apps Script Script Properties as documented in `../backend/README.md`. No TURN service is provisioned by this repository.

Do not use permanent TURN credentials in the public frontend or commit them to source control. Prefer short-lived, scoped credentials.

## Remote-input safety contract
Remote input remains disabled until the device owner separately enables it on the device for the current session. Clients accept only:
- `tap` and `swipe` with normalized coordinates in [0,1].
- `text` insertion into a currently focused editable, non-password field.

Input handlers reject stale messages, malformed coordinates and oversized text. They must stop on local stop, disconnect or session expiry; never operate on secure desktop, system permission prompts, password/credential fields or protected system surfaces. An obvious active-session indicator and local emergency stop are mandatory.

A remote participant's request never enables Android Accessibility permission or Windows input injection by itself.
