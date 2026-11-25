using System.Windows;
using System.Windows.Controls;
using Xi.XIcolab.Desktop.ViewModels;

namespace Xi.XIcolab.Desktop.Views;

public partial class DashboardView : UserControl
{
    public DashboardView() => InitializeComponent();

    private MainViewModel? Vm => DataContext as MainViewModel;

    private void GoSettings_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null) Vm.ActiveSection = NavSection.Settings;
    }

    private void GoMappings_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null) Vm.ActiveSection = NavSection.Mappings;
    }

    private void GoDownloads_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null) Vm.ActiveSection = NavSection.Downloads;
    }

    private void GoLogs_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null) Vm.ActiveSection = NavSection.LogsAndFeedback;
    }

    private async void OpenWorkbench_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is null) return;
        await Vm.LoadWorkbenchAsync();
        Vm.ActiveSection = NavSection.Workbench;
    }

    private async void RefreshState_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null) await Vm.RefreshStateAsync(silent: false);
    }

    private async void RefreshUsage_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null) await Vm.RefreshUsageAsync();
    }

    private async void RunPreflight_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null) await Vm.RunPreflightAsync();
    }

    private async void StartSession_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null) await Vm.StartSessionAsync();
    }

    private async void UpdateIdle_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null) await Vm.UpdateRunningIdleAsync();
    }

    private async void StopSession_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is null) return;
        var msg = Vm.ActiveSession.Busy
            ? Vm.L.Pick("当前实例还有任务或下载正在运行，确认停止并释放吗？", "This instance is currently busy. Stop and release it anyway?")
            : Vm.L.Pick("确认停止当前实例并释放云端资源吗？", "Stop and release the selected cloud instance?");
        var title = Vm.L.Pick("确认停止实例", "Confirm Stop");
        var res = MessageBox.Show(msg, title, MessageBoxButton.YesNo, MessageBoxImage.Warning);
        if (res == MessageBoxResult.Yes)
            await Vm.StopSessionAsync();
    }
}
