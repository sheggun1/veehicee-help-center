# Veehicee Remote Assist — Windows companion starter

This is a WPF consent-flow starter, not a remote-control agent.

Included:
- Branded Windows desktop shell.
- Six-character session code input.
- Explicit local consent gate before the UI accepts the action.

Not included:
- Authenticated signalling/session pairing.
- WebRTC desktop capture or video transport.
- Remote mouse/keyboard control.
- Persistent always-on-top sharing indicator or emergency-stop integration.
- Signing, installer, auto-update, TURN, or security review.

Do not use this as a remote-control product yet. Those capabilities require authenticated transport, per-session consent, visible indicators, command allow-lists, secure-desktop exclusions, and a security review.
## Build
Open `windows/VeehiceeRemoteAssist.sln` in Visual Studio 2022 with the .NET 8 desktop workload, or run `dotnet build windows/VeehiceeRemoteAssist.sln` on Windows.
