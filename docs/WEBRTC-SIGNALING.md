# Veehicee Remote Assist — WebRTC signalling contract

## Session authority

Apps Script issues a distinct random session token to the host and guest. The server hashes tokens at rest and derives the sender role from the token hash. Clients cannot choose their own sender role or destination.

## Message API

All requests are HTTPS POST JSON with `Content-Type: text/plain;charset=utf-8`.

- `sendSignal`: `{action, sessionId, sessionToken, payload}`
- `pollSignals`: `{action, sessionId, sessionToken}`

The payload is JSON for SDP or ICE only. Maximum encoded payload is 48 KB. Messages are routed to the other participant and expire after 120 seconds. A successful poll consumes messages addressed to the polling participant.

## WebRTC offer/answer sequence

For the native device-as-guest flow:

1. Device owner enters the session code and joins using `joinSession`.
2. The owner explicitly approves Android MediaProjection or Windows desktop capture.
3. Guest creates a WebRTC peer connection using the returned `iceServers`.
4. Guest adds its screen video track and creates an offer.
5. Guest sends `{type:"offer", description: localDescription}`.
6. Browser host polls, applies the offer, creates an answer, and sends `{type:"answer", description: localDescription}`.
7. Guest polls and applies the answer.
8. Both sides send every ICE candidate as `{type:"candidate", candidate: candidate.toJSON()}` and apply received candidates.
9. A negotiated data channel may carry chat and explicitly consented input messages. Input messages are not authorization: the device client must independently verify that its owner enabled remote input for the current session.

The browser host implementation currently accepts an incoming offer and returns an answer. Native Android and Windows clients must implement the guest side before native screen sharing can connect end-to-end.

## ICE / TURN

Create/join responses return an ICE server list. Public STUN is only a best-effort direct-connection aid. To support restrictive NATs and mobile networks, configure authenticated TURN credentials in Apps Script Script Properties as documented in `../backend/README.md`.

Do not use permanent TURN credentials in the public frontend or commit them to source control. Prefer short-lived, scoped credentials.

## Remote-input safety contract

Remote input is view-only unless the device owner separately enables it on that device for that session. Input handlers must:

- Accept only a small allow-list of actions (tap, swipe, and text insertion where supported).
- Use normalized coordinates, clamp them to [0,1], and reject malformed or oversized messages.
- Reject stale messages and messages received after local stop, disconnect, or session expiry.
- Never operate on secure desktop, system permission prompts, password/credential fields, or protected screens.
- Display an obvious active-control indicator and provide a local emergency stop.
- Require the owner to re-enable control after reconnecting or starting a new session.

A remote participant's request to enable control must never enable the device's Accessibility permission or Windows input injection by itself.
