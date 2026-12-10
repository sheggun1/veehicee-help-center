# Veehicee Remote Assist — Apps Script backend

This folder contains the Google Apps Script backend for session management and private Drive file storage.

## 1. Create the backend

1. Open [Google Apps Script](https://script.google.com/).
2. Create a new standalone project named **Veehicee Remote Assist API**.
3. Copy the contents of `Code.gs` from this folder into the Apps Script editor.
4. Save the project.
5. Select and run `setupVeehiceeRemoteAssist`.
6. Approve the Google Sheets and Google Drive permissions.
7. The setup function creates a private spreadsheet and a private Drive folder. Keep both private.

## 2. Deploy the web app

1. Select **Deploy → New deployment**.
2. Choose **Web app**.
3. Execute as: **Me**.
4. Who has access: **Anyone** (the API uses session tokens for protected actions).
5. Deploy and copy the Web App URL ending in `/exec`.

Do not publish the spreadsheet or Drive folder. Do not paste secret credentials into GitHub.

## 3. API actions

Send a POST request with a JSON body to the Web App URL:

- `{"action":"createSession","label":"Support host"}`
- `{"action":"joinSession","code":"ABC234","label":"Guest"}`
- `{"action":"endSession","sessionId":"...","sessionToken":"..."}`
- `{"action":"logActivity","sessionId":"...","sessionToken":"...","event":"SCREEN_SHARE_STARTED"}`
- `{"action":"uploadFile","sessionId":"...","sessionToken":"...","name":"notes.txt","mimeType":"text/plain","base64":"..."}`
- `{"action":"sendSignal","sessionId":"...","sessionToken":"...","payload":{"type":"offer","description":{...}}}`
- `{"action":"pollSignals","sessionId":"...","sessionToken":"..."}`

Health check: open the Web App URL in a browser. Session status: append `?action=sessionStatus&code=ABC234`.

For browser requests, use `Content-Type: text/plain;charset=utf-8` for POST to avoid a JSON preflight request. Test the deployed URL from the actual GitHub Pages origin before wiring it into the interface; Apps Script ContentService redirects and browser cross-origin behavior must be verified in the target browser.

## 4. Limits and security

- Session codes expire after 30 minutes.
- Session tokens are random and only their SHA-256 hashes are stored in Sheets.
- The guest can join once; ending or expiry invalidates both participants.
- Uploaded files are limited to 5 MB and remain private in the owner's Drive folder. This initial API does not create public sharing links.
- This is an initial backend, not a hardened production service. Add rate limiting, abuse monitoring, quotas, and stronger identity verification before public launch.
- Apps Script stores session metadata, private files, and short-lived WebRTC SDP/ICE signalling messages; it does not carry live screen video/audio. Signalling messages are routed only to the opposite authenticated session participant and deleted after retrieval or expiry. WebRTC carries media and data directly between devices.
- A browser-only website still cannot silently capture or remotely control an Android device.

## 5. Frontend integration

After deploying, keep the `/exec` URL available. The frontend should call this API for session creation/join/end and file upload. Do not place privileged Google credentials in the public frontend.

## 6. WebRTC relay configuration

The API always returns a public STUN fallback in authenticated create/join responses. For networks that block direct peer-to-peer connectivity, configure a TURN service using Apps Script **Project Settings → Script Properties**:

- `VRA_TURN_URLS`: comma-separated TURN URLs, e.g. `turn:turn.example.com:3478?transport=udp,turns:turn.example.com:5349?transport=tcp`
- `VRA_TURN_SHARED_SECRET`: the shared secret configured on your own coturn server with TURN REST API authentication enabled.
- `VRA_TURN_CREDENTIAL_TTL_SECONDS`: optional credential lifetime (300–3600 seconds; default 900).

The backend now generates per-session, time-limited coturn REST usernames and HMAC-SHA1 credentials. If your provider issues its own temporary credentials instead, you may use `VRA_TURN_USERNAME` and `VRA_TURN_CREDENTIAL` as a compatibility fallback. Only authenticated session participants receive ICE configuration. Never commit the shared secret or TURN credentials to GitHub. Without a configured TURN provider, relay connectivity is not provided.

## 7. Signalling payloads

Supported message types are `offer`, `answer`, and `candidate`. Keep payloads small; the API rejects signalling JSON larger than 48 KB. See `../docs/WEBRTC-SIGNALING.md` for the protocol sequence.


After replacing `Code.gs`, save the project and deploy a **new version** of the existing Web App deployment. The existing `/exec` URL remains the same. Do not treat the new signalling endpoints as live until the deployment has been updated and a two-device session has been tested.
