using System.Windows;
using Xi.XIcolab.Desktop.Interop;
using Xi.XIcolab.Desktop.Security;

namespace Xi.XIcolab.Desktop.Themes;

public static class ThemeManager
{
    private const string TechoUri = "Themes/ThemeAutumnTecho.xaml";
    private const string LuxeUri = "Themes/ThemeObsidianLuxe.xaml";
    private const string CuteUri = "Themes/ThemePeachSouffle.xaml";

    public static void Apply(AppThemeMode mode, Window? targetWindow = null)
    {
        var app = Application.Current;
        if (app is null) return;

        var merged = app.Resources.MergedDictionaries;
        var existingTheme = merged.FirstOrDefault(d =>
            d.Source is not null &&
            (d.Source.OriginalString.EndsWith(TechoUri, StringComparison.OrdinalIgnoreCase) ||
             d.Source.OriginalString.EndsWith(LuxeUri, StringComparison.OrdinalIgnoreCase) ||
             d.Source.OriginalString.EndsWith(CuteUri, StringComparison.OrdinalIgnoreCase)));

        var themePath = mode switch
        {
            AppThemeMode.ObsidianLuxe => LuxeUri,
            AppThemeMode.PeachSouffle => CuteUri,
            _ => TechoUri
        };
        var nextUri = new Uri($"pack://application:,,,/XIcolab.Desktop;component/{themePath}");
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
