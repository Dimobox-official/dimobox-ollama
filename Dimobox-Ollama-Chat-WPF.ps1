param([string]$Model='', [switch]$SmokeTest)
$ErrorActionPreference='Stop'
Add-Type -AssemblyName PresentationFramework,PresentationCore,WindowsBase,System.Net.Http,WindowsFormsIntegration,System.Windows.Forms
. (Join-Path $PSScriptRoot 'Dimobox-StudyTools.ps1')

$root=Join-Path $env:LOCALAPPDATA 'Dimobox Ollama'
$sessionDir=Join-Path $root 'sessions'
$appearancePath=Join-Path $root 'wpf-appearance.json'
[void][IO.Directory]::CreateDirectory($sessionDir)
function L($ru,$en){$ru}
function Write-JsonFile($path,$value){
    $temp="$path.$([Guid]::NewGuid().ToString('N')).tmp"
    [IO.File]::WriteAllText($temp,($value | ConvertTo-Json -Depth 20),[Text.UTF8Encoding]::new($false))
    try { if([IO.File]::Exists($path)){[IO.File]::Replace($temp,$path,$null)}else{[IO.File]::Move($temp,$path)} }
    finally { if([IO.File]::Exists($temp)){[IO.File]::Delete($temp)} }
}

[xml]$layout=@'
<Window xmlns="http://schemas.microsoft.com/winfx/2006/xaml/presentation"
        xmlns:x="http://schemas.microsoft.com/winfx/2006/xaml"
        Title="Dimobox Ollama" MinWidth="780" MinHeight="460" Width="1230" Height="790"
        WindowStartupLocation="CenterScreen" Background="#151515" Foreground="#F0F0F0"
        FontFamily="Segoe UI" FontSize="14">
    <Window.Resources>
        <SolidColorBrush x:Key="Accent" Color="#FF994C"/>
        <SolidColorBrush x:Key="UserFill" Color="#38291D"/>
        <Style TargetType="Button">
            <Setter Property="Background" Value="#2B2B2B"/>
            <Setter Property="Foreground" Value="#F0F0F0"/>
            <Setter Property="Padding" Value="14,8"/>
            <Setter Property="Cursor" Value="Hand"/>
            <Setter Property="Template">
                <Setter.Value><ControlTemplate TargetType="Button">
                    <Border x:Name="Body" Background="{TemplateBinding Background}" CornerRadius="9" Padding="{TemplateBinding Padding}">
                        <ContentPresenter HorizontalAlignment="Center" VerticalAlignment="Center"/>
                    </Border>
                    <ControlTemplate.Triggers>
                        <Trigger Property="IsMouseOver" Value="True"><Setter TargetName="Body" Property="Opacity" Value=".82"/></Trigger>
                        <Trigger Property="IsEnabled" Value="False"><Setter TargetName="Body" Property="Opacity" Value=".45"/></Trigger>
                    </ControlTemplate.Triggers>
                </ControlTemplate></Setter.Value>
            </Setter>
        </Style>
    </Window.Resources>
    <Grid x:Name="Columns">
        <Grid.ColumnDefinitions>
            <ColumnDefinition x:Name="LeftWidth" Width="236" MinWidth="154" MaxWidth="365"/>
            <ColumnDefinition Width="5"/>
            <ColumnDefinition Width="*" MinWidth="325"/>
            <ColumnDefinition Width="5"/>
            <ColumnDefinition x:Name="RightWidth" Width="267" MinWidth="150" MaxWidth="400"/>
        </Grid.ColumnDefinitions>
        <Border Grid.Column="0" Background="#1B1B1B" Padding="16">
            <DockPanel>
                <TextBlock DockPanel.Dock="Top" Text="Dimobox" FontSize="22" FontWeight="SemiBold" Margin="4,5,0,20"/>
                <Button x:Name="NewChat" DockPanel.Dock="Top" Content="+   Новый чат" Margin="0,0,0,16"/>
                <TextBlock DockPanel.Dock="Top" Text="История" Foreground="#B4B4B4" Margin="5,0,0,8"/>
                <ListBox x:Name="History" Background="#1B1B1B" Foreground="#EEEEEE" BorderThickness="0" DisplayMemberPath="Title"/>
            </DockPanel>
        </Border>
        <GridSplitter Grid.Column="1" Width="5" HorizontalAlignment="Stretch" Background="#303030" ShowsPreview="True"/>
        <Grid Grid.Column="2">
            <Grid.RowDefinitions><RowDefinition Height="58"/><RowDefinition Height="*"/><RowDefinition Height="Auto"/></Grid.RowDefinitions>
            <Border BorderBrush="#303030" BorderThickness="0,0,0,1" Padding="17,0">
                <DockPanel>
                    <ComboBox x:Name="Models" Width="170" DockPanel.Dock="Right" VerticalAlignment="Center" Padding="5"/>
                    <TextBlock x:Name="TitleText" Text="Новый чат" FontWeight="SemiBold" FontSize="15" VerticalAlignment="Center" TextTrimming="CharacterEllipsis" Margin="0,0,12,0"/>
                </DockPanel>
            </Border>
            <ScrollViewer Grid.Row="1" x:Name="Scroll" VerticalScrollBarVisibility="Auto" HorizontalScrollBarVisibility="Disabled">
                <StackPanel x:Name="Messages" Margin="24,18" MaxWidth="800" HorizontalAlignment="Stretch"/>
            </ScrollViewer>
            <StackPanel Grid.Row="2" Margin="18,0,18,14">
                <TextBlock x:Name="Status" Foreground="#B5B5B5" Margin="3,0,0,7" TextWrapping="Wrap" FontSize="12"/>
                <Border Background="#232323" BorderBrush="#393939" BorderThickness="1" CornerRadius="15" Padding="11">
                    <StackPanel>
                        <TextBox x:Name="Composer" MinHeight="52" MaxHeight="160" AcceptsReturn="True" TextWrapping="Wrap"
                                 VerticalScrollBarVisibility="Auto" Background="Transparent" Foreground="#F0F0F0"
                                 CaretBrush="#F0F0F0" BorderThickness="0" Padding="5"/>
                        <Button x:Name="Send" HorizontalAlignment="Right" Content="Отправить ↑" Background="{DynamicResource Accent}" Foreground="#141414"/>
                    </StackPanel>
                </Border>
            </StackPanel>
        </Grid>
        <GridSplitter Grid.Column="3" Width="5" HorizontalAlignment="Stretch" Background="#303030" ShowsPreview="True"/>
        <Border Grid.Column="4" Background="#1B1B1B" Padding="16">
            <ScrollViewer VerticalScrollBarVisibility="Auto">
                <StackPanel>
                    <TextBlock Text="Рабочая область" FontSize="17" FontWeight="SemiBold" Margin="0,9,0,13"/>
                    <Button x:Name="ChooseProject" Content="Выбрать папку…" Margin="0,0,0,8"/>
                    <TextBlock x:Name="ProjectText" Text="Проект не выбран" Foreground="#B7B7B7" TextWrapping="Wrap" Margin="0,0,0,12"/>
                    <Button x:Name="OpenProject" Content="Открыть папку" Margin="0,0,0,8"/>
                    <Button x:Name="Advanced" Content="Управление" Margin="0,0,0,8"/>
                    <Button x:Name="LegacyTools" Content="Инструменты агента" Margin="0,0,0,20"/>
                    <TextBlock Text="Акцент" Foreground="#B7B7B7" Margin="0,0,0,7"/>
                    <WrapPanel>
                        <Button x:Name="Orange" Content="Оранжевый" Margin="0,0,5,5"/>
                        <Button x:Name="Blue" Content="Синий" Margin="0,0,5,5"/>
                        <Button x:Name="Custom" Content="Свой…" Margin="0,0,0,5"/>
                    </WrapPanel>
                    <CheckBox x:Name="DefaultWindow" Content="Открывать этот чат по ярлыку" Foreground="#DDDDDD" Margin="0,12,0,5"/>
                </StackPanel>
            </ScrollViewer>
        </Border>
    </Grid>
</Window>
'@
$window=[Windows.Markup.XamlReader]::Load([Xml.XmlNodeReader]::new($layout))
foreach($name in 'History','NewChat','Models','LeftWidth','RightWidth','TitleText','Scroll','Messages','Status','Composer','Send','ChooseProject','ProjectText','OpenProject','Advanced','LegacyTools','Orange','Blue','Custom','DefaultWindow'){
    Set-Variable -Name $name -Value ($window.FindName($name))
}

$state=[pscustomobject]@{Current=$null; Pending=$null; Loading=$false; Color='#FF994C'}
$client=[Net.Http.HttpClient]::new()
$client.Timeout=[TimeSpan]::FromMinutes(5)
function Set-Accent($color){
    $parsed=[Windows.Media.ColorConverter]::ConvertFromString($color)
    $state.Color=$color
    $window.Resources['Accent']=[Windows.Media.SolidColorBrush]::new($parsed)
    $blend=[Windows.Media.Color]::FromRgb([byte](22+$parsed.R*.18),[byte](22+$parsed.G*.18),[byte](22+$parsed.B*.18))
    $window.Resources['UserFill']=[Windows.Media.SolidColorBrush]::new($blend)
    $Send.Foreground=if((.2126*$parsed.R+.7152*$parsed.G+.0722*$parsed.B) -gt 127){[Windows.Media.Brushes]::Black}else{[Windows.Media.Brushes]::White}
}
function Save-Session {
    if(!$state.Current){return}
    $state.Current.Updated=[DateTime]::Now.ToString('o')
    Write-JsonFile (Join-Path $sessionDir ($state.Current.Id+'.json')) $state.Current
}
function Add-ChatText([string]$role,[string]$value){
    $border=[Windows.Controls.Border]::new()
    $border.CornerRadius=[Windows.CornerRadius]::new(13)
    $border.Margin=[Windows.Thickness]::new(0,0,0,13)
    $border.Padding=[Windows.Thickness]::new(12,9,12,9)
    $border.HorizontalAlignment=if($role -eq 'user'){'Right'}else{'Left'}
    if($role -eq 'user'){ $border.SetResourceReference([Windows.Controls.Border]::BackgroundProperty,'UserFill') }
    $text=[Windows.Controls.TextBox]::new()
    $text.Text=$value
    $text.IsReadOnly=$true
    $text.TextWrapping='Wrap'
    $text.Background=[Windows.Media.Brushes]::Transparent
    $text.Foreground=$window.Foreground
    $text.BorderThickness=[Windows.Thickness]::new(0)
    $text.Padding=[Windows.Thickness]::new(0)
    $border.Child=$text
    [void]$Messages.Children.Add($border)
    foreach($line in $value.Split([char]10)){
        $file=$line.Trim()
        if([IO.File]::Exists($file)){
            $link=[Windows.Controls.Button]::new()
            $link.Content=[IO.Path]::GetFileName($file)
            $link.Tag=$file
            $link.HorizontalAlignment='Left'
            $link.Margin=[Windows.Thickness]::new(12,0,0,10)
            $link.Add_Click({param($sender,$eventArgs) try{Start-Process -FilePath ([string]$sender.Tag)}catch{$Status.Text=$_.Exception.Message}})
            [void]$Messages.Children.Add($link)
            if([IO.Path]::GetExtension($file) -in '.png','.jpg','.jpeg','.bmp'){
                try {
                    $source=[Windows.Media.Imaging.BitmapImage]::new()
                    $source.BeginInit()
                    $source.UriSource=[Uri]::new($file)
                    $source.CacheOption='OnLoad'
                    $source.DecodePixelWidth=600
                    $source.EndInit()
                    $image=[Windows.Controls.Image]::new()
                    $image.Source=$source;$image.MaxWidth=520;$image.MaxHeight=300
                    $image.HorizontalAlignment='Left'
                    [void]$Messages.Children.Add($image)
                } catch {}
            }
        }
    }
    $Scroll.UpdateLayout()
    $Scroll.ScrollToEnd()
}
function Read-History {
    foreach($file in Get-ChildItem -LiteralPath $sessionDir -Filter '*.json' -File | Sort-Object LastWriteTime -Descending){
        try {
            $entry=Get-Content -Encoding UTF8 -LiteralPath $file.FullName -Raw | ConvertFrom-Json
            if($entry.Id -match '^[a-f0-9]{32}$'){ $entry }
        } catch {}
    }
}
function Show-Session($session){
    $state.Current=$session
    $Messages.Children.Clear()
    $TitleText.Text=$session.Title
    $ProjectText.Text=if($session.Workspace){$session.Workspace}else{'Проект не выбран'}
    if($session.Model -and $Models.Items.Contains([string]$session.Model)){$Models.SelectedItem=[string]$session.Model}
    foreach($row in @($session.Messages)){
        if($row -and $row.role -in 'user','assistant'){ Add-ChatText $row.role ([string]$row.content) }
    }
}
function Add-Reply([string]$answer){
    $state.Current.Messages=@($state.Current.Messages)+@(@{role='assistant';content=$answer})
    Add-ChatText 'assistant' $answer
    Save-Session
}
function New-Session {
    $History.SelectedIndex=-1
    Show-Session ([pscustomobject]@{Id=[Guid]::NewGuid().ToString('N');Title='Новый чат';Model=[string]$Models.SelectedItem;Workspace='';Attachments=@();Messages=@();Created=[DateTime]::Now.ToString('o');Updated=''})
    [void]$Composer.Focus()
}
function Send-Text {
    if($state.Pending -or !$state.Current -or !$Composer.Text.Trim()){return}
    $prompt=$Composer.Text.Trim()
    $exact=Get-ExplicitStudyEquation $prompt
    if(!$exact){$exact=Get-ExplicitStudyGeometry $prompt}
    if(!$exact -and $prompt -match '^\s*([+-]?\d+/\d+)\s*([+−*×÷/-])\s*([+-]?\d+/\d+)\s*$'){
        $exact=@{kind='fraction';title='Дроби';a=$Matches[1];b=$Matches[3];op=$Matches[2].Replace('−','-').Replace('×','*').Replace('÷','/')}
    }
    if(!$exact -and !$Models.SelectedItem){$Status.Text='Выберите модель. Если список пуст, проверьте Ollama.';return}
    $Composer.Clear()
    if(!@($state.Current.Messages).Count){
        $state.Current.Title=$prompt.Substring(0,[Math]::Min(48,$prompt.Length))
        $TitleText.Text=$state.Current.Title
        [void]$History.Items.Insert(0,$state.Current)
    }
    $state.Current.Model=[string]$Models.SelectedItem
    $state.Current.Messages=@($state.Current.Messages)+@(@{role='user';content=$prompt})
    Add-ChatText 'user' $prompt
    Save-Session
    if($exact){
        try{Add-Reply (New-StudyDocument $exact (Join-Path $root 'study'))}catch{Add-Reply $_.Exception.Message}
        return
    }
    $study=$prompt -match $script:StudyRequestPattern
    $system='Отвечай кратко и на языке пользователя. К текущему сообщению пользователь не прикреплял файлы. Не сообщай о несуществующих вложениях.'
    if($study){$system+=" $script:StudyInstructions"}
    $body=@{model=$state.Current.Model;stream=$false;messages=@(@{role='system';content=$system})+@($state.Current.Messages | Select-Object -Last 20 | ForEach-Object {@{role=$_.role;content=$_.content}})}
    $payload=[Net.Http.StringContent]::new(($body | ConvertTo-Json -Depth 12 -Compress),[Text.Encoding]::UTF8,'application/json')
    $state.Pending=[pscustomobject]@{Task=$client.PostAsync('http://127.0.0.1:11434/api/chat',$payload);Payload=$payload;Study=$study}
    $Send.IsEnabled=$false;$History.IsEnabled=$false;$NewChat.IsEnabled=$false
    $Status.Text='Модель отвечает…'
    $timer.Start()
}

$timer=[Windows.Threading.DispatcherTimer]::new()
$timer.Interval=[TimeSpan]::FromMilliseconds(150)
$timer.Add_Tick({
    if(!$state.Pending.Task.IsCompleted){return}
    $timer.Stop()
    $job=$state.Pending
    $state.Pending=$null
    try {
        $response=$job.Task.GetAwaiter().GetResult()
        try {
            $body=$response.Content.ReadAsStringAsync().GetAwaiter().GetResult() | ConvertFrom-Json
            if(!$response.IsSuccessStatusCode){throw [string]$body.error}
            $answer=[string]$body.message.content
            $answer=[regex]::Replace($answer,'(?i)^\s*(?:(?:ах|ох|ой|эх|ah|oh|oops)[!,.…]+\s*)+','').Trim()
            if($job.Study){
                $match=[regex]::Match($answer,'(?s)\x60{3}(?:dimobox-study|json)\s+(\{.+?\})\s*\x60{3}')
                if($match.Success){$answer=$answer.Replace($match.Value,(New-StudyDocument ($match.Groups[1].Value | ConvertFrom-Json) (Join-Path $root 'study')))}
            }
            if(!$answer){throw 'Модель вернула пустой ответ.'}
            Add-Reply $answer
            $Status.Text=''
        }finally{$response.Dispose()}
    }catch{$Status.Text=$_.Exception.Message}
    finally{$job.Payload.Dispose();$Send.IsEnabled=$true;$History.IsEnabled=$true;$NewChat.IsEnabled=$true}
})

$NewChat.Add_Click({New-Session})
$History.Add_SelectionChanged({if($History.SelectedItem -and !$state.Pending){Show-Session $History.SelectedItem}})
$Send.Add_Click({try{Send-Text}catch{$Status.Text=$_.Exception.Message}})
$Composer.Add_PreviewKeyDown({
    param($sender,$e)
    if($e.Key -eq 'Enter' -and [Windows.Input.Keyboard]::Modifiers -eq 'None'){
        $e.Handled=$true
        try{Send-Text}catch{$Status.Text=$_.Exception.Message}
    }
})
$ChooseProject.Add_Click({
    Add-Type -AssemblyName System.Windows.Forms
    $picker=[Windows.Forms.FolderBrowserDialog]::new()
    try {
        if($picker.ShowDialog() -eq 'OK'){
            $state.Current.Workspace=$picker.SelectedPath;$ProjectText.Text=$picker.SelectedPath
            Save-Session
        }
    }finally{$picker.Dispose()}
})
$OpenProject.Add_Click({if([IO.Directory]::Exists($state.Current.Workspace)){try{Start-Process -FilePath $state.Current.Workspace}catch{$Status.Text=$_.Exception.Message}}})
$LegacyTools.Add_Click({
    try {
        $legacy=Join-Path $PSScriptRoot 'Dimobox-Ollama-Chat-GUI.ps1'
        Start-Process -FilePath (Join-Path $PSHOME 'powershell.exe') -WindowStyle Hidden -ArgumentList ('-NoProfile -STA -ExecutionPolicy Bypass -WindowStyle Hidden -File "'+$legacy+'" -Legacy')
    }catch{$Status.Text=$_.Exception.Message}
})
$Advanced.Add_Click({
    if($state.Pending){$Status.Text='Дождитесь ответа модели.';return}
    $dialog=[Windows.Window]::new()
    $dialog.Title='Управление Dimobox'
    $dialog.Owner=$window
    $dialog.Width=960;$dialog.Height=700
    $dialog.MinWidth=750;$dialog.MinHeight=490
    $dialog.WindowStartupLocation='CenterOwner'
    $hostControl=[Windows.Forms.Integration.WindowsFormsHost]::new()
    $panel=[Windows.Forms.Panel]::new()
    $hostControl.Child=$panel
    $dialog.Content=$hostControl
    $selected=[pscustomobject]@{Tag=''}
    $pick={param($tag) $selected.Tag=$tag;$dialog.Close()}.GetNewClosure()
    try {
        $source=Join-Path $PSScriptRoot 'Dimobox-Ollama-Manager.ps1'
        $settingsModule=New-Module -ScriptBlock {
            param($source,$panel,$pick)
            . $source -EmbeddedPanel $panel -SelectChatModel $pick
            Export-ModuleMember -Function @()
        } -ArgumentList $source,$panel,$pick
        [void]$dialog.ShowDialog()
        Refresh-WpfModels $selected.Tag
    }catch{$Status.Text=$_.Exception.Message}
    finally{
        $hostControl.Dispose()
        if($settingsModule){Remove-Module $settingsModule -ErrorAction SilentlyContinue}
    }
})
$Orange.Add_Click({Set-Accent '#FF994C'})
$Blue.Add_Click({Set-Accent '#5799FF'})
$Custom.Add_Click({
    Add-Type -AssemblyName System.Windows.Forms
    $picker=[Windows.Forms.ColorDialog]::new()
    try{
        if($picker.ShowDialog() -eq 'OK'){Set-Accent ('#{0:X2}{1:X2}{2:X2}' -f $picker.Color.R,$picker.Color.G,$picker.Color.B)}
    }finally{$picker.Dispose()}
})
$window.Add_Closing({
    $timer.Stop()
    $client.Dispose()
    try{Write-JsonFile $appearancePath @{Accent=$state.Color;Left=$LeftWidth.ActualWidth;Right=$RightWidth.ActualWidth;DefaultWindow=[bool]$DefaultWindow.IsChecked}}catch{}
})
try{
    $appearance=Get-Content -Encoding UTF8 -LiteralPath $appearancePath -Raw | ConvertFrom-Json
    Set-Accent $appearance.Accent
    $DefaultWindow.IsChecked=[bool]$appearance.DefaultWindow
    $LeftWidth.Width=[Windows.GridLength]::new([Math]::Min(365,[Math]::Max(154,[double]$appearance.Left)))
    $RightWidth.Width=[Windows.GridLength]::new([Math]::Min(400,[Math]::Max(150,[double]$appearance.Right)))
}catch{}
function Refresh-WpfModels([string]$preferred){
    try{
        $available=Invoke-RestMethod 'http://127.0.0.1:11434/api/tags' -TimeoutSec 2
        if(!$preferred){$preferred=[string]$Models.SelectedItem}
        $Models.Items.Clear()
        foreach($item in $available.models){[void]$Models.Items.Add([string]$item.name)}
        if($Models.Items.Count){$Models.SelectedIndex=0}
        if($preferred -and $Models.Items.Contains($preferred)){$Models.SelectedItem=$preferred}
    }catch{$Status.Text='Ollama недоступна. Проверьте запуск в разделе «Управление».'}
}
if(!$SmokeTest){Refresh-WpfModels $Model}
foreach($entry in Read-History){[void]$History.Items.Add($entry)}
if($History.Items.Count){$History.SelectedIndex=0}else{New-Session}
if($SmokeTest){
    $window.Add_ContentRendered({
        Set-Accent '#5799FF'
        $LongText=('Test line. ' * 35+ [Environment]::NewLine) * 55
        Add-ChatText 'assistant' $LongText
        $window.UpdateLayout()
        if($Scroll.ScrollableHeight -le 400 -or $state.Color -ne '#5799FF'){throw 'WPF scroll or accent smoke check failed.'}
        $window.Close()
    })
}
[void]$window.ShowDialog()
