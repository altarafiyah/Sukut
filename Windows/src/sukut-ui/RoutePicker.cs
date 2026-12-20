using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Media;

namespace Sukut;

public sealed partial class ShellView
{
    private string AllAudio => L("All system audio", "صوت النظام بالكامل");
    private bool _pickerOpen;
    private sealed record RouteItem(string Name, string Icon, ImageSource? Image, bool Current, uint? Pid, string? Device);

    private void StyleDialog(ContentDialog dialog)
    {
        dialog.CornerRadius=new CornerRadius(20);
        dialog.Resources["ContentDialogButtonSpacing"]=new GridLength(14);
        dialog.Resources["ContentDialogTitleMargin"]=new Thickness(0,0,0,18);
        dialog.Resources["ContentDialogPadding"]=new Thickness(24,20,24,20);
        dialog.Resources["ContentDialogSeparatorThickness"]=new Thickness(0);
        dialog.Resources["ContentDialogMaxWidth"]=560d;
        dialog.CloseButtonStyle=(Style)Application.Current.Resources["DialogAction"];
        dialog.PrimaryButtonStyle=(Style)Application.Current.Resources["DialogPrimary"];
        if(!_accessibility.HighContrast)
        {
            dialog.Background=Ink(Dark?0x171717u:0xfafafbu);
            dialog.Resources["ContentDialogTopOverlay"]=Ink(0,0);
            dialog.BorderBrush=Ink(Dark?0x363638u:0xd7dbdfu);
        }
        dialog.Opened+=(_,_)=>{ ArabicTypography.Apply(dialog,Arabic); if(dialog.Content is FrameworkElement page) AnimatePageContent(page); };
    }

    private ContentDialog NewPicker(string title, FrameworkElement content)
    {
        var dialog = new ContentDialog
        {
            Title=new TextBlock { Text=title,FontSize=23,FontWeight=Microsoft.UI.Text.FontWeights.SemiBold, TextWrapping=TextWrapping.Wrap },
            XamlRoot=Root.XamlRoot, RequestedTheme=Root.ActualTheme,
            FlowDirection=Root.FlowDirection, Language=Root.Language, FontFamily=FontFamily,
            Content=content, CloseButtonText=L("Cancel","إلغاء")
        };
        StyleDialog(dialog);
        AutomationProperties.SetName(dialog,title);
        return dialog;
    }

    private Button PickerRow(string label,string glyph,bool current,ImageSource? image=null,string? detail=null)
    {
        var row=new Grid { ColumnSpacing=14 };
        row.ColumnDefinitions.Add(new ColumnDefinition { Width=GridLength.Auto });
        row.ColumnDefinitions.Add(new ColumnDefinition());
        row.ColumnDefinitions.Add(new ColumnDefinition { Width=GridLength.Auto });
        var accent=ModeRgb(1,Dark);
        var symbol=new Border { Width=38, Height=38, CornerRadius=new CornerRadius(11),
            Child=image==null ? new FontIcon { Glyph=glyph,FontSize=19 }
                              : new Image { Source=image,Width=24,Height=24 } };
        var words=new StackPanel { VerticalAlignment=VerticalAlignment.Center,Spacing=2 };
        words.Children.Add(new TextBlock { Text=label, FontSize=15, FontWeight=Microsoft.UI.Text.FontWeights.SemiBold,
            TextReadingOrder=TextReadingOrder.DetectFromContent,TextWrapping=TextWrapping.Wrap });
        if(!string.IsNullOrEmpty(detail))
            words.Children.Add(new TextBlock { Text=detail,FontSize=13,Opacity=.78,TextWrapping=TextWrapping.Wrap });
        row.Children.Add(symbol);row.Children.Add(words);Grid.SetColumn(words,1);
        var button=new Button { Style=(Style)Application.Current.Resources["SoftCard"], Content=row, MinHeight=64, Padding=new Thickness(12,10,14,10),
            HorizontalAlignment=HorizontalAlignment.Stretch, HorizontalContentAlignment=HorizontalAlignment.Stretch,
            CornerRadius=new CornerRadius(13) };
        if(!_accessibility.HighContrast)
        {
            symbol.Background=Ink(current?accent:Dark?0xffffffu:0u,current?(byte)27:(byte)13);
            button.Background=current?Ink(accent,23):Ink(Dark?0x222224u:0xffffffu);
            button.BorderBrush=current?Ink(accent,184):Ink(Dark?0x333335u:0xe3e4e6u);
        }
        if(current)
        {
            var now=new TextBlock { Text=L("Current","الحالي"),FontSize=13,FontWeight=Microsoft.UI.Text.FontWeights.SemiBold,VerticalAlignment=VerticalAlignment.Center };
            if(!_accessibility.HighContrast) now.Foreground=Ink(accent);
            row.Children.Add(now);Grid.SetColumn(now,2);
        }
        AutomationProperties.SetName(button,label+(current?L(", current", "، الحالي"):""));
        return button;
    }

    private async void OpenRoute_Click(object sender, RoutedEventArgs args)
    {
        if (_pickerOpen || _quitting || _command || Root.XamlRoot == null) return;
        bool source = ReferenceEquals(sender,SourcePicker);
        bool setup = ReferenceEquals(sender,SetupOutputChoice);
        string title=source ? L("Choose audio source","اختر مصدر الصوت") : L("Choose output device","اختر جهاز الإخراج");
        var search=new TextBox { PlaceholderText=source?L("Search apps","ابحث عن تطبيق"):L("Search devices","ابحث عن جهاز"),
            MinHeight=44,Padding=new Thickness(40,10,10,10),CornerRadius=new CornerRadius(11), HorizontalAlignment=HorizontalAlignment.Stretch };
        AutomationProperties.SetName(search,search.PlaceholderText);
        var refresh=new Button { Style=PhoneText("SoftCard"), Content=new FontIcon { Glyph="\uE72C",FontSize=17 },Width=44,Height=44,Padding=new Thickness(0),CornerRadius=new CornerRadius(11) };
        AutomationProperties.SetName(refresh,L("Refresh","تحديث"));
        ToolTipService.SetToolTip(refresh,L("Refresh","تحديث"));
        var header=new Grid { ColumnSpacing=10 };
        header.ColumnDefinitions.Add(new ColumnDefinition());
        header.ColumnDefinitions.Add(new ColumnDefinition { Width=GridLength.Auto });
        header.Children.Add(search); header.Children.Add(refresh); Grid.SetColumn(refresh,1);
        header.Children.Add(new FontIcon { Glyph="\uE721", FontSize=16, Opacity=.7, HorizontalAlignment=HorizontalAlignment.Left,Margin=new Thickness(14,0,0,0),IsHitTestVisible=false });
        var choices=new StackPanel { Spacing=9 };
        var scroll=new ScrollViewer { Content=choices, MaxHeight=Math.Clamp(Root.ActualHeight-314,120,345),
            HorizontalScrollBarVisibility=ScrollBarVisibility.Disabled,VerticalScrollBarVisibility=ScrollBarVisibility.Auto };
        var message=new TextBlock { TextWrapping=TextWrapping.Wrap, FontSize=13, Opacity=.8 };
        var body=new StackPanel { Spacing=16, Width=Math.Clamp(Viewport.ActualWidth-126,220,444) };
        body.Children.Add(header);body.Children.Add(scroll);body.Children.Add(message);
        var dialog=NewPicker(title,body);
        RouteItem? picked=null;
        bool closed=false,loading=false;
        IEnumerable<RouteItem> Items()
        {
            if (!source) return _outputs.Select(x=>new RouteItem(x.Name,x.Glyph,null,x.Id==_preferences.Output,null,x.Id));
            var all=new RouteItem(AllAudio,"\uE7F4",null,_preferences.SourcePid==0,0,null);
            return _apps.Where(a=>a.Pid!=0 )
                .Select(a=>new RouteItem(a.Name,a.FallbackGlyph,a.Icon,a.Pid==_preferences.SourcePid,a.Pid,null))
                .Prepend(all);
        }

        void Fill()
        {
            if (closed) return;
            string query=search.Text.Trim();
            choices.Children.Clear();
            foreach (var item in Items().Where(x=>x.Name.Contains(query,StringComparison.CurrentCultureIgnoreCase)))
            {
                var button=PickerRow(item.Name,item.Icon,item.Current,item.Image);
                button.Click+=(_,_)=>{ picked=item; dialog.Hide(); };
                choices.Children.Add(button);
            }
            message.Text=loading ? L("Refreshing…","جارٍ التحديث…")
                : choices.Children.Count==0 ? L("No matches. Try a different search or refresh the list.","لا نتائج. غيّر البحث أو حدّث القائمة.")
                : source ? L("Open an app and refresh if it’s missing.","إذا لم يظهر التطبيق، افتحه ثم حدّث القائمة.")
                : L("Choose where to hear filtered audio.","اختر مكان سماع الصوت بعد الترشيح.");
        }
        async Task Reload()
        {
            if(closed||loading)return;
            loading=true;refresh.IsEnabled=false;
            try
            {
                // Reuse cached choices immediately. Only an explicit row click commits a route.
                message.Text=L("Refreshing…","جارٍ التحديث…");
                _lastRoutingRefresh=0;
                await RefreshRoutingChoices(source);
                loading=false;
                if(!closed)Fill();
            }
            catch(Exception e) { if(!closed)message.Text=ErrorText(e.Message); }
            finally {loading=false;refresh.IsEnabled=true;}
        }
        search.TextChanged+=(_,_)=>{Fill();scroll.ChangeView(null,0,null,true);};
        refresh.Click+=async (_,_)=>await Reload();
        dialog.Opened+=async (_,_)=>{search.Focus(FocusState.Programmatic);await Reload();};
        _pickerOpen=true;
        try
        {
            Fill();
            await dialog.ShowAsync();
        }
        finally {closed=true;_pickerOpen=false;}
        if(picked==null || _quitting || _command || (_state?.HostCommand??0)!=0)return;
        if(picked.Pid is uint pid)
        {
            if(pid==_preferences.SourcePid)return;
            if(pid!=0&&!_apps.Exists(a=>a.Pid==pid&&a.Name==picked.Name))return;
            _preferences.SourcePid=pid;
            RenderSourceAppChoices();
        }
        else if(picked.Device is string id)
        {
            if(id==_preferences.Output || !_outputs.Exists(e=>e.Id==id))return;
            _preferences.Output=id;
            RenderEngineRow();
            if(setup)RenderSetupOutput();
        }
        Save();
        if(!setup && _mode!=0)await ChangeMode(_mode,force:true);
    }

    private void PerformanceHelp_Click(object sender,RoutedEventArgs args)
    {
        if(Root.XamlRoot==null || _pickerOpen)return;
        var body=BuildBufferingHelp();
        body.FlowDirection=Root.FlowDirection;
        body.Language=Root.Language;
        ArabicTypography.Apply(body,Arabic);
        var flyout=new Flyout { Content=new ScrollViewer {
            Content=body, FontFamily=FontFamily, Width=Math.Clamp(Root.XamlRoot.Size.Width-108,200,360),
            MaxHeight=Math.Clamp(Root.XamlRoot.Size.Height*.65,170,520),
            Padding=new Thickness(0,0,14,0),FlowDirection=Root.FlowDirection, RequestedTheme=Root.ActualTheme } };
        flyout.ShowAt(PerformanceHelp);
    }

    private async void Performance_Click(object sender,RoutedEventArgs args)
    {
        if(_pickerOpen || _command || _quitting || Root.XamlRoot==null)return;
        var buffer = new BufferingControl();
        buffer.ShowTiles();
        buffer.Render(Arabic,_preferences.Buffering,_preferences.ManualBuffer,_preferences.CpuSavings);
        if(buffer.Level==3 && _state is { State:1, SmartProfile:1 or 2 or 4 })
            buffer.ShowCurrent(_state.SmartProfile,_state.CpuSavings);
        var panel = new StackPanel { Spacing=14,Width=Math.Clamp(Viewport.ActualWidth-116,230,454) };
        panel.Children.Add(buffer);
        var dialog = NewPicker(L("Engine performance","أداء المحرّك"),panel);
        dialog.PrimaryButtonText=L("Apply","تطبيق");
        _pickerOpen=true;
        try
        {
            var result=await dialog.ShowAsync();
            if(result==ContentDialogResult.Primary && !_command && !_quitting)
                Buffering_Committed(buffer,EventArgs.Empty);
        }
        finally {_pickerOpen=false;}
    }
}
