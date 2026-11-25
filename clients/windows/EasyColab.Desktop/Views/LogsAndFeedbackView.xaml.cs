using System.Windows;
using System.Windows.Controls;
using Xi.EasyColab.Desktop.ViewModels;

namespace Xi.EasyColab.Desktop.Views;

public partial class LogsAndFeedbackView : UserControl
{
    public LogsAndFeedbackView() => InitializeComponent();

    private MainViewModel? Vm => DataContext as MainViewModel;

    private async void EventsLimit_SelectionChanged(object sender, SelectionChangedEventArgs e)
    {
        if (Vm is null) return;
        if (sender is ComboBox { SelectedItem: ComboBoxItem { Tag: string raw } } && int.TryParse(raw, out var lim))
        {
            Vm.EventsLimit = lim;
            await Vm.RefreshEventsAsync();
        }
    }

    private async void RefreshEvents_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null) await Vm.RefreshEventsAsync();
    }

    private async void SubmitFeedback_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null) await Vm.SubmitFeedbackAsync();
    }
}
