using System.Windows;
using System.Windows.Controls;
using Xi.EasyColab.Desktop.ViewModels;

namespace Xi.EasyColab.Desktop.Views;

public partial class SettingsView : UserControl
{
    public SettingsView() => InitializeComponent();

    private MainViewModel? Vm => DataContext as MainViewModel;

    private async void SaveConnection_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is null) return;
        var token = PairingTokenBox.Password;
        PairingTokenBox.Clear();
        await Vm.SaveConnectionAndConnectAsync(string.IsNullOrWhiteSpace(token) ? null : token);
    }

    private async void PingServer_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null) await Vm.PingAsync();
    }

    private void ClearToken_Click(object sender, RoutedEventArgs e) => Vm?.ClearSavedToken();

    private async void BeginGoogleLogin_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null) await Vm.BeginGoogleLoginAsync();
    }

    private void OpenLoginBrowser_Click(object sender, RoutedEventArgs e) => Vm?.OpenCurrentLoginBrowserUrl();

    private async void PollLogin_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null) await Vm.PollLoginProgressOnceAsync();
    }

    private async void CompleteLogin_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null) await Vm.CompleteGoogleLoginAsync();
    }

    private void CancelLogin_Click(object sender, RoutedEventArgs e) => Vm?.CancelGoogleLogin();

    private async void SaveCivitai_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is null) return;
        var val = CivitaiKeyBox.Password.Trim();
        CivitaiKeyBox.Clear();
        if (val.Length > 0) await Vm.SaveSecretsAsync(val, false, null, false);
    }

    private async void ClearCivitai_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null) await Vm.SaveSecretsAsync(null, true, null, false);
    }

    private async void SaveHf_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is null) return;
        var val = HfTokenBox.Password.Trim();
        HfTokenBox.Clear();
        if (val.Length > 0) await Vm.SaveSecretsAsync(null, false, val, false);
    }

    private async void ClearHf_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null) await Vm.SaveSecretsAsync(null, false, null, true);
    }
}
