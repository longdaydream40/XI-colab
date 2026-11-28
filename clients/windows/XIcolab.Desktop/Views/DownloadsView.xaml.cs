using System.Windows;
using System.Windows.Controls;
using Xi.XIcolab.Desktop.ViewModels;

namespace Xi.XIcolab.Desktop.Views;

public partial class DownloadsView : UserControl
{
    public DownloadsView() => InitializeComponent();

    private MainViewModel? Vm => DataContext as MainViewModel;

    private async void SubmitDownload_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null) await Vm.SubmitDownloadAsync();
    }

    private async void QuickSaveCivitai_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is null) return;
        var val = QuickCivitaiKeyBox.Password.Trim();
        QuickCivitaiKeyBox.Clear();
        if (val.Length > 0) await Vm.SaveSecretsAsync(val, false, null, false);
    }

    private void GoSettings_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null) Vm.ActiveSection = NavSection.Settings;
    }
}
