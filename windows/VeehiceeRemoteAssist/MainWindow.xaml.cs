using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.Drawing.Imaging;
using System.IO;
using System.Linq;
using System.Net;
using System.Net.Http;
using System.Runtime.InteropServices;
using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;
using System.Threading;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Threading;
using SIPSorcery.Net;
using SIPSorceryMedia.Abstractions;
using Vpx.Net;

namespace VeehiceeRemoteAssist;

public partial class MainWindow : Window
{
    private const string ApiUrl = "https://script.google.com/macros/s/AKfycbw9T-pUogXk7hNVoVIE7dVZAKgdbbpr7t3LP03wgyDMFs3A_7k8lfbY56yiIRrqNcb2sA/exec";
    private static readonly HttpClient Http = new(new HttpClientHandler { AllowAutoRedirect = false });
    private RTCPeerConnection? _peer;
    private RTCDataChannel? _dataChannel;
    private Vp8NetVideoEncoderEndPoint? _videoEncoder;
    private DispatcherTimer? _signalTimer;
    private DispatcherTimer? _captureTimer;
    private string _sessionId = "";
    private string _sessionToken = "";
    private JsonArray _iceServers = new();
    private readonly List<RTCIceCandidateInit> _pendingCandidates = new();
    private bool _remoteDescriptionSet;
    private bool _sessionActive;
    private int _captureBusy;
    private readonly object _encoderLock = new();

    public MainWindow() => InitializeComponent();

    private async void ConnectButton_Click(object sender, RoutedEventArgs e)
    {
        var code = SessionCode.Text.Trim().ToUpperInvariant();
        if (code.Length != 6 || code.Any(c => !"ABCDEFGHJKLMNPQRSTUVWXYZ23456789".Contains(c)))
        {
            StatusText.Text = "Enter the six-character support code.";
            return;
        }
        if (ConsentCheck.IsChecked != true)
        {
            StatusText.Text = "Please approve the screen-sharing consent statement first.";
            return;
        }

        ConnectButton.IsEnabled = false;
        StatusText.Text = "Verifying the session…";
        try
        {
            var joined = await ApiPostAsync(new JsonObject
            {
                ["action"] = "joinSession",
                ["code"] = code,
                ["label"] = "Veehicee Windows device"
            });
            _sessionId = joined.GetProperty("sessionId").GetString() ?? "";
            _sessionToken = joined.GetProperty("sessionToken").GetString() ?? "";
            _iceServers = JsonNode.Parse(joined.GetProperty("iceServers").GetRawText())?.AsArray() ?? new JsonArray();
            if (string.IsNullOrWhiteSpace(_sessionId) || string.IsNullOrWhiteSpace(_sessionToken))
                throw new InvalidOperationException("The server did not return session credentials.");

            await StartWebRtcAsync();
            _sessionActive = true;
            SessionBanner.Visibility = Visibility.Visible;
            InputConsentCheck.IsEnabled = true;
            StopButton.IsEnabled = true;
            ConnectButton.Content = "Connected";
            StatusText.Text = "Connected. Your screen is being shared. Use STOP SHARING NOW to end immediately.";
            StartCaptureTimer();
            StartSignalPolling();
        }
        catch (Exception ex)
        {
            await EndSessionAsync(true);
            StatusText.Text = "Could not connect: " + ex.Message;
            ConnectButton.IsEnabled = true;
            ConnectButton.Content = "Join and share my screen";
        }
    }

    private async Task StartWebRtcAsync()
    {
        var servers = new List<RTCIceServer>();
        foreach (var node in _iceServers)
        {
            if (node is not JsonObject item) continue;
            var urls = item["urls"];
            var urlList = urls is JsonArray array
                ? array.Select(x => x?.GetValue<string>() ?? "").ToList()
                : new List<string> { urls?.GetValue<string>() ?? "" };
            foreach (var url in urlList.Where(x => x.StartsWith("stun:", StringComparison.OrdinalIgnoreCase) ||
                                                    x.StartsWith("turn:", StringComparison.OrdinalIgnoreCase) ||
                                                    x.StartsWith("turns:", StringComparison.OrdinalIgnoreCase)))
            {
                servers.Add(new RTCIceServer
                {
                    urls = url,
                    username = item["username"]?.GetValue<string>() ?? "",
                    credential = item["credential"]?.GetValue<string>() ?? ""
                });
            }
        }
        if (servers.Count == 0)
            servers.Add(new RTCIceServer { urls = "stun:stun.l.google.com:19302" });

        _peer = new RTCPeerConnection(new RTCConfiguration { iceServers = servers });
        _peer.onicecandidate += candidate =>
        {
            if (candidate == null) return;
            _ = SendSignalAsync(new JsonObject
            {
                ["type"] = "candidate",
                ["candidate"] = new JsonObject
                {
                    ["candidate"] = candidate.candidate,
                    ["sdpMid"] = candidate.sdpMid ?? "0",
                    ["sdpMLineIndex"] = candidate.sdpMLineIndex
                }
            });
        };
        _peer.onconnectionstatechange += state =>
            Dispatcher.Invoke(() => StatusText.Text = "WebRTC: " + state);

        _videoEncoder = new Vp8NetVideoEncoderEndPoint();
        _videoEncoder.RestrictFormats(format => format.Codec == VideoCodecsEnum.VP8);
        var videoTrack = new MediaStreamTrack(_videoEncoder.GetVideoSourceFormats(), MediaStreamStatusEnum.SendOnly);
        _peer.addTrack(videoTrack);
        _videoEncoder.OnVideoSourceEncodedSample += _peer.SendVideo;
        _peer.OnVideoFormatsNegotiated += formats =>
        {
            if (formats.Any()) _videoEncoder?.SetVideoSourceFormat(formats.First());
        };

        _dataChannel = await _peer.createDataChannel("vra-control");
        _dataChannel.onopen += () =>
        {
            Dispatcher.Invoke(() =>
            {
                StatusText.Text = "Secure WebRTC data channel connected. Screen sharing is active.";
                SendInputStatus();
            });
        };
        _dataChannel.onmessage += (channel, protocol, bytes) =>
        {
            try
            {
                var message = JsonNode.Parse(Encoding.UTF8.GetString(bytes))?.AsObject();
                if (message != null) HandleRemoteInput(message);
            }
            catch { }
        };

        var offer = _peer.createOffer();
        await _peer.setLocalDescription(offer);
        await SendSignalAsync(new JsonObject
        {
            ["type"] = "offer",
            ["description"] = new JsonObject { ["type"] = "offer", ["sdp"] = offer.sdp }
        });
    }

    private void StartSignalPolling()
    {
        _signalTimer?.Stop();
        _signalTimer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(1100) };
        _signalTimer.Tick += async (_, _) => await PollSignalsAsync();
        _signalTimer.Start();
    }

    private async Task PollSignalsAsync()
    {
        if (!_sessionActive || _peer == null) return;
        try
        {
            var response = await ApiPostAsync(new JsonObject
            {
                ["action"] = "pollSignals",
                ["sessionId"] = _sessionId,
                ["sessionToken"] = _sessionToken
            });
            foreach (var item in response.GetProperty("messages").EnumerateArray())
            {
                if (!item.TryGetProperty("payload", out var payload)) continue;
                var type = payload.TryGetProperty("type", out var typeNode) ? typeNode.GetString() : "";
                if (type == "answer" && payload.TryGetProperty("description", out var description))
                {
                    var result = _peer.setRemoteDescription(new RTCSessionDescriptionInit
                    {
                        type = RTCSdpType.answer,
                        sdp = description.GetProperty("sdp").GetString() ?? ""
                    });
                    if (result != SetDescriptionResultEnum.OK)
                        throw new InvalidOperationException("The support browser rejected the WebRTC answer: " + result);
                    _remoteDescriptionSet = true;
                    foreach (var candidate in _pendingCandidates.ToArray()) _peer.addIceCandidate(candidate);
                    _pendingCandidates.Clear();
                    StatusText.Text = "WebRTC answer received. Establishing the secure media path…";
                }
                else if (type == "candidate" && payload.TryGetProperty("candidate", out var candidateNode))
                {
                    var candidate = new RTCIceCandidateInit
                    {
                        candidate = candidateNode.GetProperty("candidate").GetString() ?? "",
                        sdpMid = candidateNode.TryGetProperty("sdpMid", out var mid) ? mid.GetString() : "0",
                        sdpMLineIndex = (ushort)(candidateNode.TryGetProperty("sdpMLineIndex", out var index) ? index.GetInt32() : 0)
                    };
                    if (_remoteDescriptionSet) _peer.addIceCandidate(candidate);
                    else _pendingCandidates.Add(candidate);
                }
            }
        }
        catch (Exception ex)
        {
            StatusText.Text = "Signalling: " + ex.Message;
            var reason = ex.Message.ToLowerInvariant();
            if (reason.Contains("expired") || reason.Contains("no longer active") || reason.Contains("invalid session credentials"))
                await EndSessionAsync(false);
        }
    }

    private async Task SendSignalAsync(JsonObject payload)
    {
        if (string.IsNullOrWhiteSpace(_sessionId) || string.IsNullOrWhiteSpace(_sessionToken)) return;
        await ApiPostAsync(new JsonObject
        {
            ["action"] = "sendSignal",
            ["sessionId"] = _sessionId,
            ["sessionToken"] = _sessionToken,
            ["payload"] = payload
        });
    }

    private void StartCaptureTimer()
    {
        _captureTimer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(100) };
        _captureTimer.Tick += async (_, _) =>
        {
            if (!_sessionActive || _videoEncoder == null || Interlocked.Exchange(ref _captureBusy, 1) == 1) return;
            try { await Task.Run(CaptureAndEncodeFrame); }
            catch (Exception ex) { Dispatcher.Invoke(() => StatusText.Text = "Screen capture paused: " + ex.Message); }
            finally { Interlocked.Exchange(ref _captureBusy, 0); }
        };
        _captureTimer.Start();
    }

    private void CaptureAndEncodeFrame()
    {
        if (!string.Equals(GetInputDesktopName(), "Default", StringComparison.OrdinalIgnoreCase)) return;
        var width = GetSystemMetrics(0);
        var height = GetSystemMetrics(1);
        width -= width % 2; height -= height % 2;
        if (width < 2 || height < 2) return;

        using var bitmap = new Bitmap(width, height, PixelFormat.Format24bppRgb);
        using (var graphics = Graphics.FromImage(bitmap))
            graphics.CopyFromScreen(0, 0, 0, 0, new System.Drawing.Size(width, height), CopyPixelOperation.SourceCopy);
        var rect = new Rectangle(0, 0, width, height);
        var data = bitmap.LockBits(rect, ImageLockMode.ReadOnly, PixelFormat.Format24bppRgb);
        try
        {
            var stride = Math.Abs(data.Stride);
            var bytes = new byte[stride * height];
            for (var row = 0; row < height; row++)
                Marshal.Copy(IntPtr.Add(data.Scan0, row * data.Stride), bytes, row * stride, stride);
            lock (_encoderLock) _videoEncoder?.ExternalVideoSourceRawSample(100, width, height, bytes, VideoPixelFormatsEnum.Bgr);
        }
        finally { bitmap.UnlockBits(data); }
    }

    private void HandleRemoteInput(JsonObject message)
    {
        if (!Dispatcher.CheckAccess()) { Dispatcher.BeginInvoke(new Action(() => HandleRemoteInput(message))); return; }
        if (!_sessionActive || InputConsentCheck.IsChecked != true || !IsSafeInputTarget()) return;
        var kind = message["kind"]?.GetValue<string>() ?? "";
        var sentAt = message["at"]?.GetValue<long>() ?? 0;
        var age = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds() - sentAt;
        if (age < 0 || age > 10000) return;

        try
        {
            if (kind == "tap")
            {
                var x = Normalized(message["x"]); var y = Normalized(message["y"]);
                MovePointer(x, y); mouse_event(MOUSEEVENTF_LEFTDOWN, 0, 0, 0, UIntPtr.Zero);
                mouse_event(MOUSEEVENTF_LEFTUP, 0, 0, 0, UIntPtr.Zero);
            }
            else if (kind == "swipe")
            {
                var x = Normalized(message["x"]); var y = Normalized(message["y"]);
                var x2 = Normalized(message["x2"]); var y2 = Normalized(message["y2"]);
                MovePointer(x, y); mouse_event(MOUSEEVENTF_LEFTDOWN, 0, 0, 0, UIntPtr.Zero);
                MovePointer(x2, y2); mouse_event(MOUSEEVENTF_LEFTUP, 0, 0, 0, UIntPtr.Zero);
            }
            else if (kind == "text")
            {
                var value = message["text"]?.GetValue<string>() ?? "";
                if (value.Length <= 500 && !IsFocusedPasswordField()) SendUnicodeText(value);
            }
        }
        catch { }
    }

    private static double Normalized(JsonNode? node)
    {
        var value = node?.GetValue<double>() ?? -1;
        if (double.IsNaN(value) || double.IsInfinity(value) || value < 0 || value > 1)
            throw new InvalidOperationException("Invalid remote pointer coordinate.");
        return value;
    }

    private static void MovePointer(double x, double y)
    {
        var width = GetSystemMetrics(0); var height = GetSystemMetrics(1);
        SetCursorPos((int)Math.Round(x * Math.Max(1, width - 1)), (int)Math.Round(y * Math.Max(1, height - 1)));
    }

    private static bool IsSafeInputTarget()
    {
        if (!string.Equals(GetInputDesktopName(), "Default", StringComparison.OrdinalIgnoreCase)) return false;
        var hwnd = GetForegroundWindow();
        if (hwnd != IntPtr.Zero)
        {
            GetWindowThreadProcessId(hwnd, out var pid);
            try
            {
                var name = Process.GetProcessById((int)pid).ProcessName;
                if (new[] { "winlogon", "logonui", "credentialuibroker", "consent", "lockapp" }
                    .Contains(name, StringComparer.OrdinalIgnoreCase)) return false;
            }
            catch { return false; }
        }
        return !IsFocusedPasswordField();
    }

    private static bool IsFocusedPasswordField()
    {
        try
        {
            var focused = AutomationElement.FocusedElement;
            return focused != null && focused.Current.IsPassword;
        }
        catch { return true; }
    }

    private static void SendUnicodeText(string text)
    {
        foreach (var ch in text)
        {
            keybd_event(0, (byte)ch, KEYEVENTF_UNICODE, UIntPtr.Zero);
            keybd_event(0, (byte)ch, KEYEVENTF_UNICODE | KEYEVENTF_KEYUP, UIntPtr.Zero);
        }
    }

    private void SendInputStatus()
    {
        if (_dataChannel?.readyState != RTCDataChannelState.open) return;
        var enabled = _sessionActive && InputConsentCheck.IsChecked == true;
        _dataChannel.send(JsonSerializer.Serialize(new { type = "input-status", enabled }));
    }

    private static string GetInputDesktopName()
    {
        var desktop = OpenInputDesktop(0, false, DESKTOP_READOBJECTS);
        if (desktop == IntPtr.Zero) return "";
        try
        {
            var buffer = new StringBuilder(256);
            if (!GetUserObjectInformation(desktop, UOI_NAME, buffer, buffer.Capacity * 2, out _)) return "";
            return buffer.ToString();
        }
        finally { CloseDesktop(desktop); }
    }

    private async Task<JsonElement> ApiPostAsync(JsonObject body)
    {
        var target = new Uri(ApiUrl);
        var json = body.ToJsonString();
        for (var attempt = 0; attempt < 4; attempt++)
        {
            using var request = new HttpRequestMessage(HttpMethod.Post, target)
            {
                Content = new StringContent(json, Encoding.UTF8, "text/plain")
            };
            using var response = await Http.SendAsync(request);
            if ((int)response.StatusCode is >= 300 and < 400)
            {
                var location = response.Headers.Location ?? throw new InvalidOperationException("Apps Script redirect did not include a destination.");
                target = location.IsAbsoluteUri ? location : new Uri(target, location);
                continue;
            }
            var text = await response.Content.ReadAsStringAsync();
            response.EnsureSuccessStatusCode();
            using var document = JsonDocument.Parse(text);
            if (!document.RootElement.TryGetProperty("ok", out var ok) || !ok.GetBoolean())
                throw new InvalidOperationException(document.RootElement.TryGetProperty("error", out var error) ? error.GetString() : "Apps Script request failed.");
            return document.RootElement.Clone();
        }
        throw new InvalidOperationException("The Apps Script API redirected too many times.");
    }

    private async Task EndSessionAsync(bool notifyServer)
    {
        _sessionActive = false;
        _signalTimer?.Stop(); _signalTimer = null;
        _captureTimer?.Stop(); _captureTimer = null;
        InputConsentCheck.IsChecked = false; InputConsentCheck.IsEnabled = false;
        try { _dataChannel?.close(); } catch { }
        _dataChannel = null;
        try { _peer?.close(); _peer?.Dispose(); } catch { }
        _peer = null;
        try { _videoEncoder?.Dispose(); } catch { }
        _videoEncoder = null;
        _pendingCandidates.Clear(); _remoteDescriptionSet = false;
        if (notifyServer && !string.IsNullOrWhiteSpace(_sessionId) && !string.IsNullOrWhiteSpace(_sessionToken))
        {
            try
            {
                await ApiPostAsync(new JsonObject
                {
                    ["action"] = "endSession", ["sessionId"] = _sessionId, ["sessionToken"] = _sessionToken
                });
            }
            catch { }
        }
        _sessionId = ""; _sessionToken = ""; _iceServers = new JsonArray();
        SessionBanner.Visibility = Visibility.Collapsed;
        StopButton.IsEnabled = false;
        ConnectButton.IsEnabled = true;
        ConnectButton.Content = "Join and share my screen";
        StatusText.Text = "Session ended. This computer is no longer being shared.";
    }

    private async void StopButton_Click(object sender, RoutedEventArgs e) => await EndSessionAsync(true);

    private void Window_Closed(object? sender, EventArgs e)
    {
        _sessionActive = false;
        _signalTimer?.Stop(); _captureTimer?.Stop();
        try { _dataChannel?.close(); _peer?.close(); _peer?.Dispose(); _videoEncoder?.Dispose(); } catch { }
        if (!string.IsNullOrWhiteSpace(_sessionId) && !string.IsNullOrWhiteSpace(_sessionToken))
            _ = Task.Run(async () => { try { await ApiPostAsync(new JsonObject { ["action"] = "endSession", ["sessionId"] = _sessionId, ["sessionToken"] = _sessionToken }); } catch { } });
    }

    private void InputConsentCheck_Changed(object sender, RoutedEventArgs e) => SendInputStatus();

    private const uint DESKTOP_READOBJECTS = 0x0001;
    private const int UOI_NAME = 2;
    private const uint MOUSEEVENTF_LEFTDOWN = 0x0002;
    private const uint MOUSEEVENTF_LEFTUP = 0x0004;
    private const uint KEYEVENTF_KEYUP = 0x0002;
    private const uint KEYEVENTF_UNICODE = 0x0004;

    [DllImport("user32.dll", SetLastError = true)] private static extern IntPtr OpenInputDesktop(uint flags, bool inherit, uint desiredAccess);
    [DllImport("user32.dll", SetLastError = true)] private static extern bool CloseDesktop(IntPtr desktop);
    [DllImport("user32.dll", CharSet = CharSet.Unicode, SetLastError = true)] private static extern bool GetUserObjectInformation(IntPtr handle, int index, StringBuilder info, int length, out int needed);
    [DllImport("user32.dll")] private static extern int GetSystemMetrics(int index);
    [DllImport("user32.dll")] private static extern bool SetCursorPos(int x, int y);
    [DllImport("user32.dll")] private static extern void mouse_event(uint flags, uint dx, uint dy, uint data, UIntPtr extraInfo);
    [DllImport("user32.dll")] private static extern void keybd_event(byte virtualKey, byte scanCode, uint flags, UIntPtr extraInfo);
    [DllImport("user32.dll")] private static extern IntPtr GetForegroundWindow();
    [DllImport("user32.dll")] private static extern uint GetWindowThreadProcessId(IntPtr window, out uint processId);
}
