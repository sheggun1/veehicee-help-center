# Veehicee Remote Assist

A Veehicee-branded, browser-first Progressive Web App for consent-based remote support.

## Current browser edition

- Installable PWA on supported browsers.
- Temporary six-character session codes.
- Desktop screen sharing using the browser's native screen-capture permission prompt.
- WebRTC peer-to-peer screen media using PeerJS signalling.
- Lightweight in-session text chat.
- Session termination and visible consent boundaries.
- Help Centre content at `/help/`.

## Important platform limitations

This is not unattended remote-control software. A web page cannot silently capture screens, inject system-wide mouse/touch input, open arbitrary apps, or control Android/iOS settings.

- **Windows/macOS/Linux desktop:** screen sharing works in compatible browsers such as current Chrome/Edge after the user approves the browser prompt. Remote mouse/keyboard control of the operating system is not provided by a normal web page.
- **Android/iPhone:** ordinary mobile browsers do not expose full-device screen capture or unrestricted touch injection to websites. The browser-only experience is therefore a join/help/chat flow, not full phone mirroring/control.
- **Future optional helper:** full Android remote control would require a separately installed, clearly disclosed Android helper using Android's user-approved MediaProjection and Accessibility permissions. It must show a persistent/visible session indicator and offer an immediate stop control.

## Hosting

The project is static and can be hosted on GitHub Pages:

1. Open repository Settings → Pages.
2. Choose Deploy from a branch.
3. Select `main` and `/ (root)`.
4. Save and wait for the Pages URL.
5. Open the HTTPS URL; PWA installation requires a secure context.

No paid Vercel plan is required.

## Network and privacy notes

PeerJS uses its public cloud signalling service by default. Screen media is sent through WebRTC and may require STUN/TURN relay support depending on the networks. A production deployment should use an owned signalling service and a TURN service with credentials, short-lived session tokens, rate limits, and abuse controls. Do not treat a six-character code as strong authentication; share it privately and close sessions when finished.

## Figma

Design file: https://www.figma.com/design/Nxcrrdi9qlhOAtS7IIsX55

The Figma file was created, but the available Figma MCP design-call quota was reached before editable screen composition could be completed. The working responsive interface is implemented in this repository.

## Files

- `index.html` — responsive PWA and session UI
- `manifest.webmanifest` — install metadata
- `sw.js` — offline app shell caching
- `icon.svg` — app icon
- `help/index.html` — Veehicee Help Centre starter

## Development status

Browser-first MVP scaffold. Test on HTTPS with two separate devices/browsers. Screen capture requires a compatible desktop browser and an explicit user gesture/permission.
