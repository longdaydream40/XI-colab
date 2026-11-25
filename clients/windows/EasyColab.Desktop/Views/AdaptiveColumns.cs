using System.Windows;
using System.Windows.Controls;

namespace Xi.EasyColab.Desktop.Views;

/// <summary>Measures two cards side by side on wide pages, or stacks them in reading order.</summary>
public sealed class AdaptiveColumns : Panel
{
    private const double Gap = 18;
    public static readonly DependencyProperty LeftShareProperty = DependencyProperty.Register(
        nameof(LeftShare), typeof(double), typeof(AdaptiveColumns),
        new FrameworkPropertyMetadata(0.55, FrameworkPropertyMetadataOptions.AffectsMeasure));

    public double LeftShare
    {
        get => (double)GetValue(LeftShareProperty);
        set => SetValue(LeftShareProperty, value);
    }

    private bool _measuredWide;

    protected override Size MeasureOverride(Size available)
    {
        double rawWidth = double.IsPositiveInfinity(available.Width) || double.IsNaN(available.Width)
            ? 1480
            : Math.Max(0, available.Width);
        bool wide = _measuredWide = rawWidth >= 930 && InternalChildren.Count == 2;
        double height = 0;
        for (int i = 0; i < InternalChildren.Count; i++)
        {
            var child = InternalChildren[i];
            double colWidth = wide
                ? Math.Max(0, (rawWidth - Gap) * (i == 0 ? LeftShare : 1 - LeftShare))
                : rawWidth;
            child.Measure(new Size(colWidth, double.PositiveInfinity));
            height = wide
                ? Math.Max(height, child.DesiredSize.Height)
                : height + child.DesiredSize.Height + (i > 0 ? Gap : 0);
        }
        return new Size(rawWidth, height);
    }

    protected override Size ArrangeOverride(Size finalSize)
    {
        double totalWidth = Math.Max(0, double.IsNaN(finalSize.Width) ? 0 : finalSize.Width);
        bool wide = _measuredWide && totalWidth >= Gap + 40 && InternalChildren.Count == 2;
        double leftWidth = Math.Max(0, (totalWidth - Gap) * LeftShare);
        double y = 0;
        for (int i = 0; i < InternalChildren.Count; i++)
        {
            var child = InternalChildren[i];
            double width = wide
                ? Math.Max(0, i == 0 ? leftWidth : totalWidth - Gap - leftWidth)
                : totalWidth;
            double x = wide && i == 1 ? leftWidth + Gap : 0;
            double h = Math.Max(0, child.DesiredSize.Height);
            child.Arrange(new Rect(x, y, width, h));
            if (!wide) y += h + Gap;
        }
        return finalSize;
    }
}
