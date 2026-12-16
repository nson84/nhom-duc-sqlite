param(
    [Parameter(Mandatory)][long]$WindowHandle,
    [Parameter(Mandatory)][string]$ScreenshotPath
)
$ErrorActionPreference = 'Stop'
if ($env:GITHUB_ACTIONS -ne 'true' -or $env:RUNNER_OS -ne 'Windows') { throw 'UI inspection is restricted to disposable Windows CI' }
# Run with Windows PowerShell 5.1 so the built-in .NET Framework UI Automation assemblies are available.
Add-Type -AssemblyName UIAutomationClient,UIAutomationTypes,System.Drawing,System.Windows.Forms
$window = [System.Windows.Automation.AutomationElement]::FromHandle([IntPtr]::new($WindowHandle))
if (-not $window) { throw 'Native application window is unavailable' }
$deadline = [DateTime]::UtcNow.AddSeconds(60)
do {
    $passwordFields = 0
    $setupButton = $false
    $elements = $window.FindAll([System.Windows.Automation.TreeScope]::Descendants,[System.Windows.Automation.Condition]::TrueCondition)
    foreach ($element in $elements) {
        try {
            $current = $element.Current
            if ($current.IsPassword -and $current.ControlType -eq [System.Windows.Automation.ControlType]::Edit) { $passwordFields++ }
            if ($current.ControlType -eq [System.Windows.Automation.ControlType]::Button) {
                # Keep the script ASCII for Windows PowerShell 5.1.
                $name = ([string]$current.Name).Normalize([Text.NormalizationForm]::FormD) -replace '\p{Mn}', ''
                if ($name.StartsWith('Luu mat khau', [StringComparison]::OrdinalIgnoreCase)) { $setupButton = $true }
            }
        } catch [System.Windows.Automation.ElementNotAvailableException] {}
    }
    if ($passwordFields -eq 2 -and $setupButton) { break }
    Start-Sleep -Seconds 1
} while ([DateTime]::UtcNow -lt $deadline)
$bounds = $window.Current.BoundingRectangle
$screen = [System.Windows.Forms.SystemInformation]::VirtualScreen
$left = [Math]::Max([int]$bounds.Left,$screen.Left)
$top = [Math]::Max([int]$bounds.Top,$screen.Top)
$right = [Math]::Min([int]$bounds.Right,$screen.Right)
$bottom = [Math]::Min([int]$bounds.Bottom,$screen.Bottom)
if ($right -le $left -or $bottom -le $top) { throw 'Native window has no visible screenshot bounds' }
$bitmap = [System.Drawing.Bitmap]::new($right-$left,$bottom-$top)
$graphics = [System.Drawing.Graphics]::FromImage($bitmap)
try {
    $graphics.CopyFromScreen($left,$top,0,0,[System.Drawing.Size]::new($bitmap.Width,$bitmap.Height))
    $bitmap.Save($ScreenshotPath,[System.Drawing.Imaging.ImageFormat]::Png)
} finally { $graphics.Dispose(); $bitmap.Dispose() }
if ($passwordFields -ne 2 -or -not $setupButton) { throw "Packaged first-run UI did not expose both password inputs and its save button (inputs=$passwordFields, button=$setupButton)" }
Write-Host 'PASS: Windows UI Automation found the first-run password fields and save button; screenshot saved.'
exit 0
