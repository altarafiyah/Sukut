namespace Sukut;

public sealed class UiPreferences
{
    public string Language { get; set; } = "en";
    public string Theme { get; set; } = "system";
    public string Output { get; set; } = "";
    public string Source { get; set; } = "";
    public string Capture { get; set; } = "";
    public uint SourcePid { get; set; }
    public long HostSettingsVersion { get; set; }
    public int Buffering { get; set; } = 3;
    public int CpuSavings { get; set; }
    public int ManualBuffer { get; set; }
    // Kept for older versions, which know only 100% and 82%.
    public bool Compact { get; set; }
    internal static readonly int[] InterfaceScales = [100, 90, 82, 74];
    public int InterfaceScale { get; set; }
    private int NormalScale => InterfaceScales.Contains(InterfaceScale) ? InterfaceScale : Compact ? 82 : 100;
    public int LastGain { get; set; } = 6;
    public int PreferredMode { get; set; } = 1;
    public int AmplificationDb { get; set; }
    public int OptimizedBackgroundDb { get; set; }
    public bool AdvancedOptimized { get; set; }
    public int AdvancedVoiceDb { get; set; }
    public int AdvancedMusicDb { get; set; } = -20;
    public int AdvancedBackgroundDb { get; set; }
    public bool SetupCompleted { get; set; }
    public bool CloseToTray { get; set; } = true;
    public bool CableVolumeDisabledConfirmed { get; set; }
    public bool VolumeGuideDismissed { get; set; }

    public UiPreferences Copy() => new()
    {
        Language = Language, Theme = Theme, Output = Output, Source = Source,
        InterfaceScale=NormalScale, Compact=NormalScale<100, ManualBuffer=ManualBuffer is 1 or 2 or 4 ? ManualBuffer : 0, CpuSavings=Math.Clamp(CpuSavings,0,3), LastGain=Math.Clamp(LastGain,1,20),
        Capture = Capture, SourcePid = SourcePid, Buffering = Math.Clamp(Buffering, 0, 4), AmplificationDb = Math.Clamp(AmplificationDb, 0, 20), SetupCompleted = SetupCompleted, CloseToTray = CloseToTray,
        CableVolumeDisabledConfirmed = CableVolumeDisabledConfirmed,
        HostSettingsVersion = HostSettingsVersion,
        PreferredMode = Math.Clamp(PreferredMode,1,3),
        VolumeGuideDismissed = VolumeGuideDismissed,
        OptimizedBackgroundDb = Math.Clamp(OptimizedBackgroundDb, -20, 10),
        AdvancedOptimized = AdvancedOptimized, AdvancedVoiceDb = Math.Clamp(AdvancedVoiceDb,-21,10),
        AdvancedMusicDb = Math.Clamp(AdvancedMusicDb,-21,10), AdvancedBackgroundDb = Math.Clamp(AdvancedBackgroundDb,-21,10)
    };
}
