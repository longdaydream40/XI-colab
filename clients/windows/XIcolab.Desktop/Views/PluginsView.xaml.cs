using System.Windows;
using System.Windows.Controls;
using Xi.XIcolab.Desktop.Models;
using Xi.XIcolab.Desktop.ViewModels;

namespace Xi.XIcolab.Desktop.Views;

public partial class PluginsView : UserControl
{
    public PluginsView() => InitializeComponent();

    private MainViewModel? Vm => DataContext as MainViewModel;

    private async void InspectPlugin_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null) await Vm.InspectPluginAsync();
    }

    private async void InstallAndDeploy_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null) await Vm.InstallPreviewPluginAsync(andDeploy: true);
    }

    private async void InstallOnly_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null) await Vm.InstallPreviewPluginAsync(andDeploy: false);
    }

    private async void CancelDeployJob_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null) await Vm.CancelPluginJobAsync();
    }

    private async void RefreshPlugins_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null) await Vm.RefreshStateAsync(silent: false);
    }

    private async void TogglePlugin_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null && sender is Button { Tag: InstalledPluginModel plugin })
            await Vm.TogglePluginAsync(plugin.Id, !plugin.Enabled);
    }

    private async void DeployPlugin_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null && sender is Button { Tag: InstalledPluginModel plugin })
            await Vm.DeployPluginAsync(plugin);
    }

    private async void UpdatePlugin_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null && sender is Button { Tag: string id })
            await Vm.UpdatePluginAsync(id);
    }

    private async void UninstallPlugin_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null && sender is Button { Tag: string id })
            await Vm.UninstallPluginAsync(id);
    }
}
