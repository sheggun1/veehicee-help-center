# Veehicee Remote Assist

A Veehicee-branded, browser-first Progressive Web App for consent-based remote support.

## Current browser edition

- Installable PWA on supported browsers.
- Temporary six-character session codes.
- Remote-device screen sharing initiated by the device owner using the browser's native screen-capture permission prompt (desktop browsers only).
- WebRTC peer-to-peer screen media using PeerJS signalling.
- Lightweight in-session text chat.
- Session termination and visible consent boundaries.
- Help Centre content at `/help/`.

## Important platform limitations

This is not unattended remote-control software. A web page cannot silently capture screens, inject system-wide mouse/touch input, open arbitrary apps, or control Android/iOS settings.

- **Windows/macOS/Linux desktop:** screen sharing works in compatible browsers such as current Chrome/Edge after the user approves the browser prompt. Remote mouse/keyboard control of the operating system is not provided by a normal web page.
- **Android/iPhone:** ordinary mobile browsers do not expose full-device screen capture or unrestricted touch injection to websites. The browser-only experience is therefore a join/help/chat flow, not full phone mirroring/control.
- **Future optional helper:** full Android remote control would require a separately installed, clearly disclosed Android helper using Android's user-approved MediaProjection and Accessibility permissions. It must show a persistent/visible session indicator and offer an immediate stop control.

## Website and PWA deployment

The project is a static website and installable Progressive Web App. The `pages-deploy.yml` GitHub Actions workflow deploys the repository root to GitHub Pages on pushes to `main`.

If Pages has not been enabled for this repository yet, open Settings → Pages and set the build/deployment source to GitHub Actions. After the first successful deployment, open `https://sheggun1.github.io/veehicee-help-center/` over HTTPS.

### Install the PWA

- **Android (Chrome):** open the website, tap **Install app**, then confirm Install. If the browser does not show an install prompt, use the browser menu → Install app / Add to Home screen.
- **Windows (Edge/Chrome):** open the website and select **Install app** in the address bar or browser menu.
- **iPhone/iPad (Safari):** tap Share → Add to Home Screen. iOS does not expose the same automatic install prompt as Chromium browsers.

The website also registers a service worker and caches its app shell for offline reopening. A live support session still requires an internet connection. No paid Vercel plan is required.

## Network and privacy notes

PeerJS uses its public cloud signalling service by default. Screen media is sent through WebRTC and may require STUN/TURN relay support depending on the networks. A production deployment should use an owned signalling service and a TURN service with credentials, short-lived session tokens, rate limits, and abuse controls. Do not treat a six-character code as strong authentication; share it privately and close sessions when finished.

## Files

- `index.html` — responsive PWA and session UI
- `manifest.webmanifest` — install metadata
- `sw.js` — offline app shell caching
- `icon.svg` — app icon
- `help/index.html` — Veehicee Help Centre starter

## Development status

The shared signalling layer now relays authenticated, short-lived SDP/ICE messages through Apps Script. Browser host, Android guest and Windows guest source paths are wired to that contract. The Android companion uses MediaProjection plus native WebRTC; its optional AccessibilityService accepts only owner-enabled tap, swipe and text commands, and blocks Android system settings/permission surfaces and password fields. The Windows companion uses desktop capture, WebRTC/VP8 and an explicit local input-consent switch; it blocks secure desktops, known credential processes and UI Automation password fields.

Both native projects now pass their GitHub Actions builds. Android debug APK and self-contained Windows x64 build artifacts have been generated. Real-device, browser-to-device and network testing is still required before release. TURN is supported by configuration but is not provisioned: add your own TURN provider's short-lived credentials to Apps Script Script Properties. Public STUN alone will not work on every mobile or corporate network.


## Native companion source starters

- `android/`: Android guest app with session-code join, owner-approved MediaProjection, native WebRTC video, authenticated SDP/ICE polling, and optional Accessibility-based tap/swipe/text input.
- `windows/`: Windows WPF guest app with local consent, desktop capture, WebRTC/VP8 transmission, authenticated SDP/ICE polling, and owner-approved mouse/text input.
- `.github/workflows/android-build.yml`: Android debug build workflow.
- `.github/workflows/windows-build.yml`: Windows WPF build workflow.
- `docs/WEBRTC-SIGNALING.md`: shared native/browser WebRTC signalling contract.

These are source foundations, not finished native remote-control clients. The browser edition and native starters must pass device testing and security review before being described as production-ready.


## Latest verified build artifacts

- [Android debug APK — GitHub Actions run #35](https://github.com/sheggun1/veehicee-help-center/actions/runs/48626589149)
- [Windows x64 self-contained app — GitHub Actions run #13](https://github.com/sheggun1/veehicee-help-center/actions/runs/48626705612)
