using System.Windows;
using System.Windows.Controls;
using Xi.EasyColab.Desktop.ViewModels;

namespace Xi.EasyColab.Desktop.Views;

public partial class DownloadsView : UserControl
{
    public DownloadsView() => InitializeComponent();

    private MainViewModel? Vm => DataContext as MainViewModel;

    private async void SubmitDownload_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null) await Vm.SubmitDownloadAsync();
    }

    private void GoSettings_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null) Vm.ActiveSection = NavSection.Settings;
    }
}
