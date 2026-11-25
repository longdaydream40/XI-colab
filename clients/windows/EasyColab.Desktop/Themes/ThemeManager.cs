using System.Windows;
using Xi.EasyColab.Desktop.Interop;
using Xi.EasyColab.Desktop.Security;

namespace Xi.EasyColab.Desktop.Themes;

public static class ThemeManager
{
    private const string LuxeUri = "Themes/ThemeObsidianLuxe.xaml";
    private const string CuteUri = "Themes/ThemePeachSouffle.xaml";

    public static void Apply(AppThemeMode mode, Window? targetWindow = null)
    {
        var app = Application.Current;
        if (app is null) return;

        var merged = app.Resources.MergedDictionaries;
        var existingTheme = merged.FirstOrDefault(d =>
            d.Source is not null &&
            (d.Source.OriginalString.EndsWith(LuxeUri, StringComparison.OrdinalIgnoreCase) ||
             d.Source.OriginalString.EndsWith(CuteUri, StringComparison.OrdinalIgnoreCase)));

        var themePath = mode == AppThemeMode.ObsidianLuxe ? LuxeUri : CuteUri;
        var nextUri = new Uri($"pack://application:,,,/EasyColab.Desktop;component/{themePath}");
        var nextDict = new ResourceDictionary { Source = nextUri };

        if (existingTheme is not null)
        {
            var idx = merged.IndexOf(existingTheme);
            merged[idx] = nextDict;
        }
        else
        {
            merged.Insert(0, nextDict);
        }

        if (targetWindow is not null)
        {
            DwmBackdrop.ApplyGlassBackdrop(targetWindow, darkTitleBar: mode == AppThemeMode.ObsidianLuxe);
        }
    }
}
