using System.Runtime.InteropServices;
using System.Runtime.InteropServices.WindowsRuntime;
using System.Text.Json.Serialization;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Media;
using Microsoft.UI.Xaml.Media.Imaging;
using Windows.Storage;
using Windows.Storage.FileProperties;

namespace Sukut;

public sealed partial class SourceApp
{
    [JsonIgnore] public ImageSource? Icon { get; internal set; }
    [JsonIgnore] public string FallbackGlyph => Pid == 0 ? "\uE7F4" : "\uE737";
    [JsonIgnore] public Visibility IconVisibility => Icon == null ? Visibility.Collapsed : Visibility.Visible;
    [JsonIgnore] public Visibility FallbackVisibility => Icon == null ? Visibility.Visible : Visibility.Collapsed;
}

internal sealed class SourceAppIcons
{
    private const int Capacity = 48;
    private readonly Dictionary<string, ImageSource> _cache = new(StringComparer.OrdinalIgnoreCase);
    private readonly Queue<string> _order = new();

    public async Task Populate(List<SourceApp> apps)
    {
        // Resolve process paths off the UI/native-engine threads. Cache by path,
        // not PID: Windows can reuse a PID after an app exits.
        var paths = await Task.Run(() => apps.Where(app => app.Pid != 0)
            .Select(app => (App: app, Path: SourceAppDiscovery.ProcessPath(app.Pid)))
            .Where(item => !string.IsNullOrEmpty(item.Path)).ToArray());

        // Small batches avoid a burst of shell/file requests for many sessions.
        foreach (var batch in paths.Chunk(4))
            await Task.WhenAll(batch.Select(async item => item.App.Icon = await Load(item.Path!)));
    }

    private async Task<ImageSource?> Load(string path)
    {
        if (_cache.TryGetValue(path, out var existing)) return existing;
        ImageSource? icon = null;
        try
        {
            var file = await StorageFile.GetFileFromPathAsync(path);
            using var thumbnail = await file.GetThumbnailAsync(ThumbnailMode.SingleItem, 24, ThumbnailOptions.UseCurrentScale);
            // An empty thumbnail is not an icon.
            if (thumbnail is { Type: ThumbnailType.Icon or ThumbnailType.Image, Size: > 0 })
            {
                var bitmap = new BitmapImage { DecodePixelWidth = 24, DecodePixelHeight = 24 };
                await bitmap.SetSourceAsync(thumbnail);
                icon = bitmap;
            }
        }
        catch { /* Fall through to the icon stored in the program itself. */ }
        icon ??= await FromProgram(path);
        // A busy shell can fail once. Try again on the next refresh.
        if (icon == null) return null;
        if (!_cache.ContainsKey(path))
        {
            while (_cache.Count >= Capacity && _order.TryDequeue(out var oldest)) _cache.Remove(oldest);
            _order.Enqueue(path);
        }
        _cache[path] = icon;
        return icon;
    }

    private static async Task<ImageSource?> FromProgram(string path)
    {
        try
        {
            const int size = 32;
            byte[]? pixels = await Task.Run(() => ProgramIcon(path, size));
            if (pixels == null) return null;
            var bitmap = new WriteableBitmap(size, size);
            using (var stream = bitmap.PixelBuffer.AsStream()) stream.Write(pixels, 0, pixels.Length);
            bitmap.Invalidate();
            return bitmap;
        }
        catch { return null; /* Closed or protected apps keep the Fluent symbol. */ }
    }

    // The program's first icon as premultiplied BGRA.
    private static byte[]? ProgramIcon(string path, int size)
    {
        var icons = new IntPtr[1];
        if (PrivateExtractIcons(path, 0, size, size, icons, null, 1, 0) is 0 or uint.MaxValue || icons[0] == IntPtr.Zero) return null;
        IntPtr dc = CreateCompatibleDC(IntPtr.Zero), bitmap = IntPtr.Zero, previous = IntPtr.Zero;
        try
        {
            var info = new BitmapInfo { Size = 40, Width = size, Height = -size, Planes = 1, Bits = 32 };
            bitmap = CreateDIBSection(dc, ref info, 0, out var bits, IntPtr.Zero, 0);
            if (bitmap == IntPtr.Zero) return null;
            previous = SelectObject(dc, bitmap);
            if (!DrawIconEx(dc, 0, 0, icons[0], size, size, 0, IntPtr.Zero, 3)) return null;
            var pixels = new byte[size * size * 4];
            Marshal.Copy(bits, pixels, 0, pixels.Length);
            bool alpha = false;
            for (int i = 3; i < pixels.Length && !alpha; i += 4) alpha = pixels[i] != 0;
            // Old icons have a mask instead of alpha. Keep their drawn pixels.
            if (!alpha)
                for (int i = 0; i < pixels.Length; i += 4)
                    pixels[i + 3] = (byte)((pixels[i] | pixels[i + 1] | pixels[i + 2]) != 0 ? 255 : 0);
            return pixels;
        }
        finally
        {
            if (previous != IntPtr.Zero) SelectObject(dc, previous);
            if (bitmap != IntPtr.Zero) DeleteObject(bitmap);
            DeleteDC(dc);
            DestroyIcon(icons[0]);
        }
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct BitmapInfo
    {
        internal uint Size; internal int Width, Height; internal ushort Planes, Bits;
        internal uint Compression, ImageSize; internal int HorizontalDensity, VerticalDensity;
        internal uint Used, Important, Color;
    }
    [DllImport("user32.dll", EntryPoint = "PrivateExtractIconsW", CharSet = CharSet.Unicode)]
    private static extern uint PrivateExtractIcons(string file, int index, int width, int height, IntPtr[] icons, uint[]? ids, uint count, uint flags);
    [DllImport("user32.dll")] private static extern bool DrawIconEx(IntPtr dc, int x, int y, IntPtr icon, int width, int height, uint step, IntPtr brush, uint flags);
    [DllImport("user32.dll")] private static extern bool DestroyIcon(IntPtr icon);
    [DllImport("gdi32.dll")] private static extern IntPtr CreateCompatibleDC(IntPtr dc);
    [DllImport("gdi32.dll")] private static extern IntPtr CreateDIBSection(IntPtr dc, ref BitmapInfo info, uint usage, out IntPtr bits, IntPtr section, uint offset);
    [DllImport("gdi32.dll")] private static extern IntPtr SelectObject(IntPtr dc, IntPtr item);
    [DllImport("gdi32.dll")] private static extern bool DeleteObject(IntPtr item);
    [DllImport("gdi32.dll")] private static extern bool DeleteDC(IntPtr dc);
}
