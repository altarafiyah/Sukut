using System.Buffers.Binary;
using System.IO.Compression;
using System.Numerics;
using Microsoft.UI.Composition;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Hosting;
using Microsoft.UI.Xaml.Media;
using Windows.UI;
namespace Sukut;

/// <summary>What the waves look like: how close together, how high (voice, music, background) and in which colours.</summary>
internal readonly record struct WaveLook(double Squeeze, Vector3 Levels, bool On, Color Accent, Color A, Color B, Color C)
{
    internal Color Band(int i) => (i % 3) switch { 0 => A, 1 => B, _ => C };
}

/// <summary>
/// The waves behind the power button. Every ribbon is painted once into a picture. After that the graphics
/// chip squeezes, moves and colours the six pictures by itself, at the full rate of the screen. The window
/// has nothing to do for a frame, so a busy window cannot make the waves stutter.
/// There is one pattern: a mode brings its waves closer together, and never fades into another one.
/// </summary>
internal sealed class WaveScene
{
    // The pattern reaches further out than the card, so there is more of the same wave to move in.
    private const double Reach = 1.48, Middle = 98 / 232d, Full = 1.08, Tall = 90;
    private const int Lines = 9;
    private static readonly double[] Offsets = [.28, 1.82, 3.55];

    private sealed class Ribbon
    {
        public required ContainerVisual Place;      // squeeze and height, for a mode
        public required SpriteVisual Sheet;         // the picture, which drifts slowly
        public required CompositionSurfaceBrush Mask;
        public required CompositionColorGradientStop[] Stops;
        public double Amplitude;
    }
    private readonly FrameworkElement _host;
    internal FrameworkElement Host => _host;
    private readonly Compositor _compositor;
    private readonly ContainerVisual _root, _light;
    private readonly RectangleClip _clip;
    private readonly SpriteVisual _dust;
    private readonly CompositionSurfaceBrush _dustMask;
    private readonly CompositionColorBrush _dustInk;
    private readonly Ribbon[] _ribbons = new Ribbon[6];
    private readonly CompositionEasingFunction _ease, _sway;
    private readonly float _corner;
    private WaveLook _look;
    private bool _shown, _drifting, _resting, _painted;
    private Vector2 _size;
    private (int, int) _made;
    private int _turn;

    internal WaveScene(FrameworkElement host, float corner)
    {
        _host = host; _corner = corner;
        _compositor = ElementCompositionPreview.GetElementVisual(host).Compositor;
        _ease = _compositor.CreateCubicBezierEasingFunction(new(.22f, .08f), new(.2f, 1));
        _sway = _compositor.CreateCubicBezierEasingFunction(new(.37f, 0), new(.63f, 1));
        _root = _compositor.CreateContainerVisual(); _light = _compositor.CreateContainerVisual();
        _clip = _compositor.CreateRectangleClip(); _root.Clip = _clip; _root.Children.InsertAtTop(_light);
        _light.Opacity = 0;
        _dustMask = _compositor.CreateSurfaceBrush(); _dustMask.Stretch = CompositionStretch.Fill;
        _dustInk = _compositor.CreateColorBrush();
        var dust = _compositor.CreateMaskBrush(); dust.Source = _dustInk; dust.Mask = _dustMask;
        _dust = _compositor.CreateSpriteVisual(); _dust.Brush = dust; _light.Children.InsertAtTop(_dust);
        for (int i = 0; i < 6; i++)
        {
            int side = i / 3;
            var ink = _compositor.CreateLinearGradientBrush();
            // From the far end of the pattern to the middle of the card.
            ink.StartPoint = new(side, 0); ink.EndPoint = new(1 - side, 0);
            var stops = new[] { 0f, (float)At(0), (float)At(.29), (float)At(.58), 1f }.Select(x => _compositor.CreateColorGradientStop(x, default)).ToArray();
            foreach (var stop in stops) ink.ColorStops.Add(stop);
            var mask = _compositor.CreateSurfaceBrush(); mask.Stretch = CompositionStretch.Fill;
            var brush = _compositor.CreateMaskBrush(); brush.Source = ink; brush.Mask = mask;
            var sheet = _compositor.CreateSpriteVisual(); sheet.Brush = brush;
            var place = _compositor.CreateContainerVisual(); place.Children.InsertAtTop(sheet);
            _light.Children.InsertAtTop(place);
            _ribbons[i] = new() { Place = place, Sheet = sheet, Mask = mask, Stops = stops, Amplitude = 75 * (1 - i % 3 * .19) };
        }
        ElementCompositionPreview.SetElementChildVisual(host, _root);
        host.SizeChanged += (_, _) => Fit();
        host.Loaded += (_, _) => Fit();
        Fit();
    }
    /// <summary>Where a point of the pattern stands in the picture. 0 is the edge of the card and 1 its middle.</summary>
    private static double At(double u) => (u + Reach - 1) / Reach;

    private void Fit()
    {
        var size = new Vector2((float)_host.ActualWidth, (float)_host.ActualHeight);
        if (size.X < 2 || size.Y < 2) return;
        double scale = _host.XamlRoot?.RasterizationScale ?? 1;
        if (size != _size)
        {
            _size = size; float half = size.X / 2, middle = (float)(size.Y * Middle), wide = (float)(half * Reach), high = (float)(size.Y * 2 * Tall / 232);
            _root.Size = _light.Size = _dust.Size = size; _clip.Right = size.X; _clip.Bottom = size.Y;
            _clip.TopLeftRadius = _clip.TopRightRadius = _clip.BottomLeftRadius = _clip.BottomRightRadius = new(_corner);
            for (int i = 0; i < 6; i++)
            {
                var ribbon = _ribbons[i];
                // Both turn around the middle of the card, where the button is.
                ribbon.Place.Offset = new(half, middle, 0);
                ribbon.Sheet.Size = new(wide, high); ribbon.Sheet.AnchorPoint = new(i < 3 ? 1 : 0, .5f);
            }
            if (_drifting) { bool rest = _resting; Drift(false); Drift(true); Rest(rest); }
        }
        var wanted = ((int)Math.Ceiling(size.X * scale), (int)Math.Ceiling(size.Y * scale));
        if (wanted != _made) Paint(wanted, scale);
    }

    /// <summary>Paints the pictures again for another size. While the window is being resized the old ones are stretched.</summary>
    private async void Paint((int Wide, int High) wanted, double scale)
    {
        int turn = ++_turn;
        if (_made != default) await Task.Delay(180);
        if (turn != _turn) return;
        var pictures = await Task.Run(() =>
        {
            var all = new byte[7][];
            Parallel.For(0, 7, i => all[i] = i == 6 ? Dust(wanted.Wide, wanted.High, scale) : Sheet(i / 3, i % 3, (int)Math.Ceiling(wanted.Wide / 2d * Reach), (int)Math.Ceiling(wanted.High * 2 * Tall / 232), scale));
            return all;
        });
        if (turn != _turn) return;
        _made = wanted;
        for (int i = 0; i < 7; i++)
        {
            var stream = new MemoryStream(pictures[i], false).AsRandomAccessStream();
            var surface = LoadedImageSurface.StartLoadFromStream(stream);
            surface.LoadCompleted += (_, _) => stream.Dispose();
            var brush = i == 6 ? _dustMask : _ribbons[i].Mask;
            var before = brush.Surface as LoadedImageSurface;
            brush.Surface = surface; before?.Dispose();
        }
        _painted = true;
    }

    /// <summary>Goes to a look from wherever the waves are now, also in the middle of another change.</summary>
    internal void Show(WaveLook look, bool animate)
    {
        if (_shown && look == _look) return;
        bool power = !_shown || look.On != _look.On, colours = !_shown || (look.A, look.B, look.C, look.Accent) != (_look.A, _look.B, _look.C, _look.Accent);
        // Waves that come on begin flat; ones that go off keep their look until they are gone.
        var time = TimeSpan.FromMilliseconds(!animate || !_shown && !_painted ? 0 : power ? 420 : colours ? 460 : 190);
        // Sukut comes on: everything is heard for a moment, and then the music sinks.
        bool coming = animate && _shown && !_look.On && look.On;
        _shown = true; _look = look;
        Move(_light, "Opacity", look.On ? 1 : 0, time);
        Colour(_dustInk, look.Accent, time);
        float wide = (float)(1 / (1 + (Reach - 1) * look.Squeeze));
        for (int i = 0; i < 6; i++)
        {
            var ribbon = _ribbons[i];
            float level = (i % 3) switch { 0 => look.Levels.X, 1 => look.Levels.Y, _ => look.Levels.Z };
            // A wave that has gone flat is not worth drawing: it fades on its way down.
            Move(ribbon.Place, "Opacity", Math.Clamp((level - .07f) / .23f, 0, 1), coming ? TimeSpan.FromMilliseconds(1150) : time);
            var size = new Vector3(wide, look.On ? Math.Max(.015f, level / (float)Full) : .015f, 1);
            if (coming)
            {
                var rise = _compositor.CreateVector3KeyFrameAnimation(); rise.Duration = TimeSpan.FromMilliseconds(1150);
                rise.InsertKeyFrame(0, new(wide, .015f, 1)); rise.InsertKeyFrame(.36f, i % 3 == 1 ? new(wide, .88f, 1) : size, _ease);
                rise.InsertKeyFrame(1, size, _sway); ribbon.Place.StartAnimation("Scale", rise);
            }
            else Scale(ribbon.Place, size, time);
            int side = i / 3; Color first = look.Band(i % 3 + 2 * side), second = look.Band(i % 3 + 1);
            // The far end only comes into sight when the waves are squeezed, and it is a little brighter then.
            Colour(ribbon.Stops[0], Fade(first, 55), time);
            Colour(ribbon.Stops[1], Fade(first, (byte)(55 + 95 * look.Squeeze)), time);
            Colour(ribbon.Stops[2], Fade(first, 212), time);
            Colour(ribbon.Stops[3], Fade(second, 255), time);
            Colour(ribbon.Stops[4], Fade(second, 0), time);
        }
    }
    private static Color Fade(Color color, byte alpha) => Color.FromArgb(alpha, color.R, color.G, color.B);
    private void Move(CompositionObject target, string property, float to, TimeSpan time)
    {
        var step = _compositor.CreateScalarKeyFrameAnimation(); step.InsertKeyFrame(1, to, _ease); step.Duration = Any(time); target.StartAnimation(property, step);
    }
    private void Scale(CompositionObject target, Vector3 to, TimeSpan time)
    {
        var step = _compositor.CreateVector3KeyFrameAnimation(); step.InsertKeyFrame(1, to, _ease); step.Duration = Any(time); target.StartAnimation("Scale", step);
    }
    private void Colour(CompositionObject target, Color to, TimeSpan time)
    {
        var step = _compositor.CreateColorKeyFrameAnimation(); step.InterpolationColorSpace = CompositionColorSpace.Rgb; step.InsertKeyFrame(1, to, _ease); step.Duration = Any(time); target.StartAnimation("Color", step);
    }
    private static TimeSpan Any(TimeSpan time) => time > TimeSpan.Zero ? time : TimeSpan.FromMilliseconds(1);

    /// <summary>The slow movement while Sukut is on.</summary>
    internal void Drift(bool on)
    {
        if (on == _drifting) return;
        _drifting = on; _resting = false;
        for (int n = 0; n < 6; n++)
        {
            var sheet = _ribbons[n].Sheet;
            if (!on) { sheet.StopAnimation("Scale.Y"); sheet.StopAnimation("Offset.X"); continue; }
            float way = _size.X / 900 * (n % 2 == 0 ? 1 : -1);
            Sway(sheet, "Scale.Y", .79f + n * .016f, 1.075f, 1.7 + n * .27);
            Sway(sheet, "Offset.X", -15 * way, 15 * way, 2.3 + n * .34);
        }
    }
    /// <summary>Stops the slow movement where it is, or goes on from there. It costs nothing while it rests.</summary>
    internal void Rest(bool on)
    {
        if (!_drifting || on == _resting) return;
        _resting = on;
        foreach (var control in Controls()) { control.PlaybackRate = 1; if (on) control.Pause(); else control.Resume(); }
    }
    /// <summary>Slower waves on the way to their rest.</summary>
    internal void Slow(float rate)
    {
        if (_drifting && !_resting) foreach (var control in Controls()) control.PlaybackRate = rate;
    }
    private IEnumerable<AnimationController> Controls()
    {
        foreach (var ribbon in _ribbons)
            foreach (string property in new[] { "Scale.Y", "Offset.X" })
                if (ribbon.Sheet.TryGetAnimationController(property) is { } control) yield return control;
    }
    private void Sway(CompositionObject target, string property, float from, float to, double seconds)
    {
        var step = _compositor.CreateScalarKeyFrameAnimation();
        step.InsertKeyFrame(0, from); step.InsertKeyFrame(1, to, _sway); step.Duration = TimeSpan.FromSeconds(seconds);
        step.Direction = AnimationDirection.Alternate; step.IterationBehavior = AnimationIterationBehavior.Forever;
        target.StartAnimation(property, step);
    }

    // ----- the pictures --------------------------------------------------------------------------------------

    /// <summary>How high the pattern stands. Beyond the edge of the card it rises softly again.</summary>
    private static double Envelope(double u) => u < 0 ? .13 + .24 * Math.Sin(-u * 3.1)
        : (.13 + .87 * Math.Pow(Math.Max(0, Math.Sin(Math.PI * Math.Pow(u, 1.16))), 1.7)) * Math.Min(1, (1 - u) / .23);

    /// <summary>One ribbon of nine lines, as an opacity for each pixel.</summary>
    internal static byte[] Sheet(int side, int band, int wide, int high, double scale)
    {
        var cover = new float[wide * high];
        double speed = band == 1 ? 11.6 : 9.3, offset = Offsets[band] + side * .9, tall = (side == 0 ? -75 : 75) * (1 - band * .19) * Full * high / (2 * Tall);
        var y = new double[Lines, wide + 2];
        for (int x = -1; x <= wide; x++)
        {
            double place = (x + .5) / wide, u = (side == 0 ? place : 1 - place) * Reach - (Reach - 1), phase = u * speed + offset, height = u >= 1 ? 0 : Envelope(u) * tall;
            double first = Math.Sin(phase) * (.85 + .15 * Math.Sin(phase * 1.4)) + .17 * Math.Sin(phase * 1.71);
            double second = Math.Sin(phase + 1.85 + .42 * Math.Sin(u * 6 + side)) * .52, third = Math.Cos(phase * .63 + side) * .82;
            for (int line = 0; line < Lines; line++) { double q = line / (Lines - 1d); y[line, x + 1] = high / 2d + height * (first * (1 - q) + second * q + q * (1 - q) * third); }
        }
        for (int line = 0; line < Lines; line++)
        {
            double thick = (line == 0 ? 1.5 : 1) * scale / 2, strong = line == 0 ? .92 : .065 + .19 * Math.Pow(1 - line / (Lines - 1d), 3);
            for (int x = 0; x < wide; x++)
            {
                double at = y[line, x + 1], slope = (y[line, x + 2] - y[line, x]) / 2, steep = Math.Sqrt(1 + slope * slope), far = (thick + .5) * steep;
                for (int row = Math.Max(0, (int)(at - far - .5)); row <= Math.Min(high - 1, (int)(at + far + .5)); row++)
                {
                    double ink = Math.Clamp(thick + .5 - Math.Abs(row + .5 - at) / steep, 0, Math.Min(1, 2 * thick)) * strong;
                    if (ink > 0) { ref float pixel = ref cover[row * wide + x]; pixel = (float)(1 - (1 - pixel) * (1 - ink)); }
                }
            }
        }
        return Png(cover, wide, high);
    }
    /// <summary>The faint grid and the specks behind the waves.</summary>
    private static byte[] Dust(int wide, int high, double scale)
    {
        var cover = new float[wide * high]; double across = wide / 900d, down = high / 232d;
        void Add(int x, int row, double ink) { if (x >= 0 && row >= 0 && x < wide && row < high) { ref float pixel = ref cover[row * wide + x]; pixel = (float)(1 - (1 - pixel) * (1 - ink)); } }
        for (double x = 28; x < 900; x += 28) for (int row = 0; row < high; row++) Add((int)(x * across), row, 9 / 255d);
        for (double row = 28; row < 232; row += 28) for (int x = 0; x < wide; x++) Add(x, (int)(row * down), 9 / 255d);
        var random = new Random(42); double round = .8 * Math.Max(1, scale);
        for (int i = 0; i < 112; i++)
        {
            double strong = random.Next(30, 115) / 255d, x = random.Next(8, 892) * across, row = random.Next(22, 171) * down;
            for (int b = (int)(row - round - 1); b <= row + round + 1; b++) for (int a = (int)(x - round - 1); a <= x + round + 1; a++)
                Add(a, b, strong * Math.Clamp(round + .5 - Math.Sqrt((a + .5 - x) * (a + .5 - x) + (b + .5 - row) * (b + .5 - row)), 0, 1));
        }
        return Png(cover, wide, high);
    }
    /// <summary>White with an opacity for each pixel.</summary>
    private static byte[] Png(float[] cover, int wide, int high)
    {
        var raw = new byte[high * (1 + wide * 2)];
        for (int row = 0, at = 0; row < high; row++) { at++; for (int x = 0; x < wide; x++) { raw[at++] = 255; raw[at++] = (byte)(cover[row * wide + x] * 255 + .5f); } }
        using var file = new MemoryStream(); file.Write([137, 80, 78, 71, 13, 10, 26, 10]);
        var header = new byte[13]; BinaryPrimitives.WriteInt32BigEndian(header, wide); BinaryPrimitives.WriteInt32BigEndian(header.AsSpan(4), high); header[8] = 8; header[9] = 4;
        Chunk(file, "IHDR"u8, header);
        using (var packed = new MemoryStream()) { using (var zip = new ZLibStream(packed, CompressionLevel.Fastest, true)) zip.Write(raw); Chunk(file, "IDAT"u8, packed.ToArray()); }
        Chunk(file, "IEND"u8, []);
        return file.ToArray();
    }
    private static void Chunk(MemoryStream file, ReadOnlySpan<byte> name, byte[] data)
    {
        Span<byte> number = stackalloc byte[4]; BinaryPrimitives.WriteInt32BigEndian(number, data.Length); file.Write(number); file.Write(name); file.Write(data);
        uint sum = 0xffffffff; foreach (byte b in name) sum = Sums[(sum ^ b) & 255] ^ sum >> 8; foreach (byte b in data) sum = Sums[(sum ^ b) & 255] ^ sum >> 8;
        BinaryPrimitives.WriteUInt32BigEndian(number, ~sum); file.Write(number);
    }
    private static readonly uint[] Sums = Enumerable.Range(0, 256).Select(i => { uint c = (uint)i; for (int k = 0; k < 8; k++) c = (c & 1) != 0 ? 0xedb88320 ^ c >> 1 : c >> 1; return c; }).ToArray();
}
