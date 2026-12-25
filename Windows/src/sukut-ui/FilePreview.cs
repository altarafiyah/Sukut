using System.Runtime.InteropServices.WindowsRuntime;
using Windows.Devices.Enumeration;
using Windows.Media;
using Windows.Media.Core;
using Windows.Media.MediaProperties;
using Windows.Media.Playback;
using Windows.Storage;

namespace Sukut;

/// <summary>
/// Plays a recording before and after filtering. Two players share one clock: the original file
/// with its picture, and the filtered sound made while it plays. Switching only mutes one of them,
/// so the position stays exactly the same.
/// </summary>
public sealed class FilePreview : IDisposable
{
    private readonly FileEngine _file;
    private readonly MediaTimelineController _clock = new();
    private readonly MediaPlayer _filtered = new() { CommandManager = { IsEnabled = false } };
    private readonly object _gate = new();
    private readonly short[] _made = new short[4800 * 2], _plain = new short[4800 * 2];
    private MediaStreamSource? _stream;
    private MediaSource? _originalSource, _filteredSource;
    private FileMix _mix;
    private long _next;
    private bool _original, _disposed;
    public MediaPlayer Picture { get; } = new() { CommandManager = { IsEnabled = false } };
    public event Action<string>? Failed;
    public event Action? Changed;

    public FilePreview(FileEngine file, FileMix mix) { _file = file; _mix = mix; }

    /// <param name="output">The speaker to use while live filtering owns the default device, or empty.</param>
    public async Task Open(string output)
    {
        var source = await StorageFile.GetFileFromPathAsync(_file.Path);
        var descriptor = new AudioStreamDescriptor(AudioEncodingProperties.CreatePcm(48000, 2, 16));
        _stream = new MediaStreamSource(descriptor) { CanSeek = true, Duration = _file.Duration, BufferTime = TimeSpan.FromMilliseconds(300) };
        _stream.Starting += Starting;
        _stream.SampleRequested += Requested;
        if (output.Length > 0)
        {
            // Live filtering would filter this page's sound again, "Original" included.
            var device = await DeviceInformation.CreateFromIdAsync(@"\\?\SWD#MMDEVAPI#" + output + "#{e6327cad-dcec-4949-ae8a-991e976a79d2}");
            Picture.AudioDevice = device; _filtered.AudioDevice = device;
        }
        if (_disposed) return;
        _originalSource = MediaSource.CreateFromStorageFile(source);
        _filteredSource = MediaSource.CreateFromMediaStreamSource(_stream);
        foreach (var player in new[] { Picture, _filtered })
        {
            player.TimelineController = _clock;
            player.MediaFailed += (_, args) => { if (!_disposed) Failed?.Invoke(args.Error == MediaPlayerError.SourceNotSupported ? "unsupported" : "unavailable"); };
        }
        Mute();
        Picture.Source = _originalSource; _filtered.Source = _filteredSource;
        _clock.Pause();
        _clock.StateChanged += (_, _) => { if (!_disposed) Changed?.Invoke(); };
    }

    public bool Playing => _clock.State == MediaTimelineControllerState.Running;
    public TimeSpan Position => _clock.Position;
    public bool Original { get => _original; set { _original = value; Mute(); } }
    private void Mute() { Picture.IsMuted = !_original; _filtered.IsMuted = _original; }
    public void Play() => _clock.Resume();
    public void Pause() { if (Playing) _clock.Pause(); }
    public void Seek(TimeSpan time) => _clock.Position = time < TimeSpan.Zero ? TimeSpan.Zero : time > _file.Duration ? _file.Duration : time;
    public void SetMix(FileMix mix)
    {
        lock (_gate) { if (_mix == mix) return; _mix = mix; }
        // Starting from the same place again also replaces what was already prepared.
        _clock.Position = _clock.Position;
    }

    private void Starting(MediaStreamSource sender, MediaStreamSourceStartingEventArgs args)
    {
        var wait = args.Request.GetDeferral();
        var start = args.Request.StartPosition;
        Task.Run(() =>
        {
            try
            {
                lock (_gate)
                {
                    if (_disposed) return;
                    var time = start ?? TimeSpan.FromSeconds(_next / 48000d);
                    _file.Seek(time, _mix);
                    _next = (long)Math.Round(time.TotalSeconds * 48000);
                    if (start != null) args.Request.SetActualStartPosition(time);
                }
            }
            catch (FileProblem problem) { sender.NotifyError(MediaStreamSourceErrorStatus.DecodeError); Failed?.Invoke(problem.Reason); }
            finally { wait.Complete(); }
        });
    }

    private void Requested(MediaStreamSource sender, MediaStreamSourceSampleRequestedEventArgs args)
    {
        var wait = args.Request.GetDeferral();
        Task.Run(() =>
        {
            try
            {
                lock (_gate)
                {
                    int frames = _disposed ? 0 : _file.Read(_made, _plain);
                    if (frames == 0) return; // no sample means the end
                    var bytes = new byte[frames * 4];
                    Buffer.BlockCopy(_made, 0, bytes, 0, bytes.Length);
                    var sample = MediaStreamSample.CreateFromBuffer(bytes.AsBuffer(), TimeSpan.FromTicks(_next * 10_000_000 / 48000));
                    sample.Duration = TimeSpan.FromTicks(frames * 10_000_000L / 48000);
                    args.Request.Sample = sample;
                    _next += frames;
                }
            }
            catch (FileProblem problem) { sender.NotifyError(MediaStreamSourceErrorStatus.DecodeError); Failed?.Invoke(problem.Reason); }
            finally { wait.Complete(); }
        });
    }

    public void Dispose()
    {
        if (_disposed) return;
        _disposed = true;
        try { _clock.Pause(); } catch (Exception) { }
        Picture.Source = null; _filtered.Source = null;
        Picture.Dispose(); _filtered.Dispose();
        _originalSource?.Dispose(); _filteredSource?.Dispose();
    }
}
