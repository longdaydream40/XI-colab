using System.Windows;
using System.Windows.Controls;
using Xi.EasyColab.Desktop.Models;
using Xi.EasyColab.Desktop.ViewModels;

namespace Xi.EasyColab.Desktop.Views;

public partial class MappingsView : UserControl
{
    public MappingsView() => InitializeComponent();

    private MainViewModel? Vm => DataContext as MainViewModel;

    private void ApplyKrea2_Click(object sender, RoutedEventArgs e) => Vm?.ApplyKrea2Preset();
    private void AddMapping_Click(object sender, RoutedEventArgs e) => Vm?.AddOrUpdateMapping();

    private void RemoveMapping_Click(object sender, RoutedEventArgs e)
    {
        if (sender is Button { Tag: string cat }) Vm?.RemoveMapping(cat);
    }

    private async void SaveMappings_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null) await Vm.SaveMappingsAsync();
    }

    private async void RunPreflight_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null) await Vm.RunPreflightAsync();
    }

    private async void RefreshDrive_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is null) return;
        var current = Vm.DriveBreadcrumbs.LastOrDefault()?.Id ?? "root";
        await Vm.BrowseDriveAsync(current, resetStack: current == "root");
    }

    private async void Breadcrumb_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null && sender is Button { Tag: DriveBreadcrumbModel crumb })
            await Vm.NavigateDriveBreadcrumbAsync(crumb);
    }

    private async void EnterDriveFolder_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null && sender is Button { Tag: DriveFolderItemModel folder })
            await Vm.BrowseDriveAsync(folder.Id, pushName: folder.Name);
    }

    private void PickDriveFolder_Click(object sender, RoutedEventArgs e)
    {
        if (sender is Button { Tag: string id }) Vm?.SelectFolderForMapping(id);
    }

    private async void LoadMoreDrive_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null) await Vm.LoadMoreDriveAsync();
    }
}
