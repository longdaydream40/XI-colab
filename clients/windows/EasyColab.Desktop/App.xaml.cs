using System.IO;
using System.Text;
using System.Windows;
using System.Windows.Threading;

namespace Xi.EasyColab.Desktop;

public partial class App : Application
{
    protected override void OnStartup(StartupEventArgs e)
    {
        DispatcherUnhandledException += OnDispatcherUnhandledException;
        AppDomain.CurrentDomain.UnhandledException += OnDomainUnhandledException;
        TaskScheduler.UnobservedTaskException += OnUnobservedTaskException;
        base.OnStartup(e);
    }

    private static void OnDispatcherUnhandledException(object sender, DispatcherUnhandledExceptionEventArgs e)
    {
        var logPath = WriteCrashLog("UI", e.Exception);
        MessageBox.Show(
            $"哎呀，XIcolab 刚才遇到了一点小意外，没能顺利继续运行呢～\n\n已将英文技术详情保存到：\n{logPath}\n\n可以重新打开试试，或把该日志发给我们排查哦。",
            "XIcolab 温柔提示",
            MessageBoxButton.OK,
            MessageBoxImage.Information);
        e.Handled = true;
    }

    private static void OnDomainUnhandledException(object sender, UnhandledExceptionEventArgs e)
    {
        if (e.ExceptionObject is Exception ex)
        {
            var logPath = WriteCrashLog("Domain", ex);
            if (e.IsTerminating)
            {
                try
                {
                    MessageBox.Show(
                        $"哎呀，XIcolab 启动时遇到了一点小问题呢～\n\n英文技术日志已保存到：\n{logPath}",
                        "XIcolab 启动提示",
                        MessageBoxButton.OK,
                        MessageBoxImage.Information);
                }
                catch { /* ignore */ }
            }
        }
    }

    private static void OnUnobservedTaskException(object? sender, UnobservedTaskExceptionEventArgs e)
    {
        WriteCrashLog("Task", e.Exception);
        e.SetObserved();
    }

    private static string WriteCrashLog(string source, Exception ex)
    {
        try
        {
            var dir = Path.Combine(
                Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                "EasyColabComfy");
            Directory.CreateDirectory(dir);
            var path = Path.Combine(dir, "crash.log");
            var entry = $"[{DateTimeOffset.Now:O}] ({source}) {ex}\n\n";
            File.AppendAllText(path, entry, Encoding.UTF8);
            return path;
        }
        catch
        {
            return "%LOCALAPPDATA%\\EasyColabComfy\\crash.log";
        }
    }
}
