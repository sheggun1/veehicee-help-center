using System.Windows;

namespace VeehiceeRemoteAssist;

public partial class MainWindow : Window
{
    public MainWindow() => InitializeComponent();

    private void ConnectButton_Click(object sender, RoutedEventArgs e)
    {
        var code = SessionCode.Text.Trim().ToUpperInvariant();
        if (code.Length != 6 || code.Any(c => !char.IsLetterOrDigit(c)))
        {
            StatusText.Text = "Enter the six-character support code.";
            return;
        }
        if (ConsentCheck.IsChecked != true)
        {
            StatusText.Text = "Please approve the consent statement first.";
            return;
        }
        StatusText.Text = "Consent recorded locally. Network connection is not implemented in this starter.";
    }
}
