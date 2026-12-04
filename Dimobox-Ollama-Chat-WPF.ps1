param([string]$Model='', [switch]$SmokeTest, [string]$SessionId='', [switch]$RunImageCommand)
$ErrorActionPreference='Stop'
Add-Type -AssemblyName PresentationFramework,PresentationCore,WindowsBase,System.Net.Http,WindowsFormsIntegration,System.Windows.Forms
. (Join-Path $PSScriptRoot 'Dimobox-StudyTools.ps1')
. (Join-Path $PSScriptRoot 'Dimobox-ChatAttachments.ps1')

$root=Join-Path $env:LOCALAPPDATA 'Dimobox Ollama'
$sessionDir=Join-Path $root 'sessions'
$appearancePath=Join-Path $root 'wpf-appearance.json'
$settingsPath=Join-Path $root 'settings.json'
function Get-ChatSettings {
    try { Get-Content -Raw -Encoding UTF8 -LiteralPath $settingsPath | ConvertFrom-Json } catch {}
}
[void][IO.Directory]::CreateDirectory($sessionDir)
function L($ru,$en){$ru}
function Write-JsonFile($path,$value){
    $temp="$path.$([Guid]::NewGuid().ToString('N')).tmp"
    $backup="$temp.bak"
    [IO.File]::WriteAllText($temp,($value | ConvertTo-Json -Depth 20),[Text.UTF8Encoding]::new($false))
    try { if([IO.File]::Exists($path)){[IO.File]::Replace($temp,$path,$backup)}else{[IO.File]::Move($temp,$path)} }
    finally {
        if([IO.File]::Exists($temp)){[IO.File]::Delete($temp)}
        if([IO.File]::Exists($backup)){[IO.File]::Delete($backup)}
    }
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
        <Style x:Key="ChatHistoryItem" TargetType="ListBoxItem">
            <Setter Property="Foreground" Value="#EEEEEE"/>
            <Setter Property="HorizontalContentAlignment" Value="Stretch"/>
            <Setter Property="Template">
                <Setter.Value><ControlTemplate TargetType="ListBoxItem">
                    <Border x:Name="Row" Background="Transparent" CornerRadius="7" Margin="0,1" Padding="9,8">
                        <TextBlock Text="{Binding Title}" TextTrimming="CharacterEllipsis" Foreground="{TemplateBinding Foreground}"/>
                    </Border>
                    <ControlTemplate.Triggers>
                        <Trigger Property="IsMouseOver" Value="True"><Setter TargetName="Row" Property="Background" Value="#262626"/></Trigger>
                        <Trigger Property="IsSelected" Value="True"><Setter TargetName="Row" Property="Background" Value="#343434"/></Trigger>
                        <Trigger Property="IsKeyboardFocused" Value="True"><Setter TargetName="Row" Property="BorderBrush" Value="#686868"/><Setter TargetName="Row" Property="BorderThickness" Value="1"/></Trigger>
                    </ControlTemplate.Triggers>
                </ControlTemplate></Setter.Value>
            </Setter>
        </Style>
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
        <Style x:Key="IconButton" TargetType="Button" BasedOn="{StaticResource {x:Type Button}}">
            <Setter Property="Width" Value="39"/>
            <Setter Property="Height" Value="37"/>
            <Setter Property="FontFamily" Value="Segoe MDL2 Assets"/>
            <Setter Property="FontSize" Value="16"/>
            <Setter Property="Padding" Value="0"/>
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
                <TextBox x:Name="SearchChats" DockPanel.Dock="Top" ToolTip="Поиск чатов" AutomationProperties.Name="Поиск чатов"
                         Background="#232323" Foreground="#EEEEEE" BorderBrush="#393939" CaretBrush="#EEEEEE" Padding="7" Margin="0,0,0,8"/>
                <ListBox x:Name="History" Background="#1B1B1B" Foreground="#EEEEEE" BorderThickness="0"
                         ScrollViewer.HorizontalScrollBarVisibility="Disabled" ItemContainerStyle="{StaticResource ChatHistoryItem}">
                    <ListBox.ContextMenu>
                        <ContextMenu>
                            <MenuItem x:Name="RenameChat" Header="Переименовать чат…"/>
                            <MenuItem x:Name="ExportChat" Header="Сохранить переписку…"/>
                            <MenuItem x:Name="CopyChat" Header="Копировать переписку"/>
                            <Separator/>
                            <MenuItem x:Name="DeleteChat" Header="Удалить чат…"/>
                        </ContextMenu>
                    </ListBox.ContextMenu>
                </ListBox>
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
                    <StackPanel x:Name="ComposeArea" AllowDrop="True">
                        <WrapPanel x:Name="AttachmentChips"/>
                        <TextBox x:Name="Composer" AutomationProperties.Name="Сообщение" MinHeight="52" MaxHeight="160" AcceptsReturn="True" TextWrapping="Wrap"
                                 VerticalScrollBarVisibility="Auto" Background="Transparent" Foreground="#F0F0F0"
                                 CaretBrush="#F0F0F0" BorderThickness="0" Padding="5"/>
                        <DockPanel LastChildFill="False">
                            <Button x:Name="Attach" DockPanel.Dock="Left" Style="{StaticResource IconButton}" Content="&#xE723;"
                                    ToolTip="Прикрепить файлы" AutomationProperties.Name="Прикрепить файлы"/>
                            <Button x:Name="Camera" DockPanel.Dock="Left" Style="{StaticResource IconButton}" Content="&#xE722;" Margin="6,0,0,0"
                                    ToolTip="Камера" AutomationProperties.Name="Открыть камеру"/>
                            <Button x:Name="Send" DockPanel.Dock="Right" Style="{StaticResource IconButton}" Content="&#xE724;"
                                    ToolTip="Отправить (Enter)" AutomationProperties.Name="Отправить"
                                    Background="{DynamicResource Accent}" Foreground="#141414"/>
                        </DockPanel>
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
                    <Button x:Name="ProjectFiles" Content="Файлы проекта" Margin="0,0,0,8"/>
                    <Button x:Name="OpenProject" Content="Открыть папку" Margin="0,0,0,8"/>
                    <Button x:Name="Terminal" Content="Терминал проекта" Margin="0,0,0,8"/>
                    <Button x:Name="WslTerminal" Content="Терминал WSL" Margin="0,0,0,8"/>
                    <Button x:Name="GitChanges" Content="Изменения Git" Margin="0,0,0,8"/>
                    <Button x:Name="PairAndroid" Content="Связать с Android" Margin="0,0,0,8"/>
                    <Button x:Name="Plugins" Content="Плагины" Margin="0,0,0,8"/>
                    <Button x:Name="Permissions" Content="Разрешения агента" Margin="0,0,0,8"/>
                    <Button x:Name="Advanced" Content="Управление" Margin="0,0,0,8"/>
                    <Button x:Name="LegacyTools" Content="Классический режим" ToolTip="Инструменты агента, плагины команд и настройка рабочих сред" Margin="0,0,0,16"/>
                    <TextBlock Text="Размер текста" Foreground="#B7B7B7" Margin="0,0,0,7"/>
                    <Slider x:Name="ChatFontSize" Minimum="12" Maximum="24" Value="14" TickFrequency="1" IsSnapToTickEnabled="True"
                            AutomationProperties.Name="Размер текста чата" Margin="0,0,0,14"/>
                    <TextBlock Text="Акцент" Foreground="#B7B7B7" Margin="0,0,0,7"/>
                    <WrapPanel>
                        <Button x:Name="Orange" Content="Оранжевый" Margin="0,0,5,5"/>
                        <Button x:Name="Blue" Content="Синий" Margin="0,0,5,5"/>
                        <Button x:Name="Custom" Content="Свой…" Margin="0,0,0,5"/>
                    </WrapPanel>
                    <Expander Header="Примеры" Foreground="#DDDDDD" Margin="0,9,0,0">
                        <Button x:Name="Demo3d" Margin="0,6,0,8">
                            <TextBlock Text="3D-демо · Неоновая трасса" TextWrapping="Wrap" TextAlignment="Center"/>
                        </Button>
                    </Expander>
                </StackPanel>
            </ScrollViewer>
        </Border>
    </Grid>
</Window>
'@
$window=[Windows.Markup.XamlReader]::Load([Xml.XmlNodeReader]::new($layout))
foreach($name in 'History','SearchChats','RenameChat','ExportChat','NewChat','Models','LeftWidth','RightWidth','TitleText','Scroll','Messages','Status','Composer','ComposeArea','AttachmentChips','Attach','Send','ChooseProject','ProjectText','OpenProject','Terminal','Plugins','Permissions','Advanced','LegacyTools','Orange','Blue','Custom','Camera','WslTerminal','GitChanges','ChatFontSize','Demo3d','PairAndroid','ProjectFiles'){
    Set-Variable -Name $name -Value ($window.FindName($name))
}

$state=[pscustomobject]@{
    Current=$null; Pending=$null; Loading=$false; Color='#FF994C'
    Attachments=[System.Collections.Generic.List[string]]::new()
}
$httpHandler=[Net.Http.HttpClientHandler]::new()
$httpHandler.AllowAutoRedirect=$false
$client=[Net.Http.HttpClient]::new($httpHandler)
$client.MaxResponseContentBufferSize=24MB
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
    $state.Current | Add-Member -NotePropertyName Draft -NotePropertyValue $Composer.Text -Force
    $state.Current | Add-Member -NotePropertyName Attachments -NotePropertyValue $state.Attachments.ToArray() -Force
    $state.Current.Updated=[DateTime]::Now.ToString('o')
    Write-JsonFile (Join-Path $sessionDir ($state.Current.Id+'.json')) $state.Current
}
function Open-WpfPath([string]$path){
    try { Start-Process -FilePath $path } catch { $Status.Text=$_.Exception.Message }
}
function Add-ChatText([string]$role,[string]$value){
    $notes=@()
    if($role -eq 'assistant'){
        $notes=@([regex]::Matches($value,'(?is)<work_note>(.*?)</work_note>') | ForEach-Object {$_.Groups[1].Value.Trim()})
        $value=[regex]::Replace($value,'(?is)<(think|work_note)>.*?(?:</\1>|$)','').Trim()
    }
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
    $fontBinding=[Windows.Data.Binding]::new('Value')
    $fontBinding.Source=$ChatFontSize
    [void]$text.SetBinding([Windows.Controls.Control]::FontSizeProperty,$fontBinding)
    $text.BorderThickness=[Windows.Thickness]::new(0)
    $text.Padding=[Windows.Thickness]::new(0)
    $text.ContextMenu=[Windows.Controls.ContextMenu]::new()
    $copy=[Windows.Controls.MenuItem]::new()
    $copy.Header='Копировать';$copy.Tag=$text
    $copy.Add_Click({
        param($sender,$eventArgs)
        $field=$sender.Tag
        $value=if($field.SelectionLength){$field.SelectedText}else{$field.Text}
        try{[Windows.Clipboard]::SetText($value)}catch{$Status.Text=$_.Exception.Message}
    })
    $quote=[Windows.Controls.MenuItem]::new()
    $quote.Header='Цитировать';$quote.Tag=$text
    $quote.Add_Click({
        param($sender,$eventArgs)
        $field=$sender.Tag
        $value=if($field.SelectionLength){$field.SelectedText}else{$field.Text}
        $prefix=if($Composer.Text){[Environment]::NewLine+[Environment]::NewLine}else{''}
        $Composer.AppendText($prefix+(($value -split '\r?\n' | ForEach-Object {'> '+$_}) -join [Environment]::NewLine)+[Environment]::NewLine)
        $Composer.CaretIndex=$Composer.Text.Length
        [void]$Composer.Focus()
    })
    [void]$text.ContextMenu.Items.Add($copy)
    [void]$text.ContextMenu.Items.Add($quote)
    $content=[Windows.Controls.StackPanel]::new()
    if($value){[void]$content.Children.Add($text)}
    if($notes.Count){
        $details=[Windows.Controls.TextBox]::new()
        $details.IsReadOnly=$true;$details.TextWrapping='Wrap'
        $details.Foreground=[Windows.Media.BrushConverter]::new().ConvertFromString('#AAAAAA')
        $details.Background=[Windows.Media.Brushes]::Transparent
        $details.BorderThickness=[Windows.Thickness]::new(0)
        $details.FontSize=12
        $details.Text=$notes -join ([Environment]::NewLine*2)
        $expander=[Windows.Controls.Expander]::new()
        $expander.Header='Ход работы';$expander.Foreground=$details.Foreground
        $expander.Content=$details
        [void]$content.Children.Add($expander)
    }
    $border.Child=$content
    [void]$Messages.Children.Add($border)
    foreach($line in $value.Split([char]10)){
        $file=$line.Trim()
        if([IO.File]::Exists($file)){
            $link=[Windows.Controls.Button]::new()
            $link.Content=[IO.Path]::GetFileName($file)
            $link.Tag=$file
            $link.HorizontalAlignment='Left'
            $link.Margin=[Windows.Thickness]::new(12,0,0,10)
            $link.Add_Click({param($sender,$eventArgs) Open-WpfPath ([string]$sender.Tag)})
            $menu=[Windows.Controls.ContextMenu]::new()
            $save=[Windows.Controls.MenuItem]::new()
            $save.Header='Сохранить как…';$save.Tag=$file
            [void]$menu.Items.Add($save)
            $link.ContextMenu=$menu
            $save.Add_Click({
                param($sender,$eventArgs)
                $picker=[Microsoft.Win32.SaveFileDialog]::new()
                $picker.FileName=[IO.Path]::GetFileName([string]$sender.Tag)
                if($picker.ShowDialog($window)){
                    try{Copy-Item -LiteralPath ([string]$sender.Tag) -Destination $picker.FileName -Force}
                    catch{$Status.Text=$_.Exception.Message}
                }
            })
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
    foreach($match in [regex]::Matches($value,'https?://[^\s<>"\]]+')){
        $url=$match.Value.TrimEnd('.',',',')','!')
        $button=[Windows.Controls.Button]::new()
        $button.Content=$url
        $button.ToolTip=$url
        $button.Foreground=[Windows.Media.BrushConverter]::new().ConvertFromString('#78B3FF')
        $button.HorizontalAlignment='Left'
        $button.MaxWidth=370
        $button.Tag=$url
        $button.Add_Click({param($sender,$eventArgs) Open-WpfPath ([string]$sender.Tag)})
        [void]$Messages.Children.Add($button)
    }
    if(!$state.Loading){$Scroll.ScrollToEnd()}
}
function Read-History {
    foreach($file in Get-ChildItem -LiteralPath $sessionDir -Filter '*.json' -File | Sort-Object LastWriteTime -Descending){
        try {
            $entry=Get-Content -Encoding UTF8 -LiteralPath $file.FullName -Raw | ConvertFrom-Json
            if($entry.Id -match '^[a-f0-9]{32}$'){ $entry }
        } catch {}
    }
}
function Save-WpfDraft {
    if(!$state.Current){return}
    $previous=$state.Current
    $stored=@($previous.Attachments | Where-Object {$_})
    if($Composer.Text -ceq [string]$previous.Draft -and ($stored -join [char]0) -ceq ($state.Attachments -join [char]0)){return}
    Save-Session
    if(!$SearchChats.Text.Trim() -and !$History.Items.Contains($previous)){
        $History.Items.Insert(0,$previous)
    }
}
function Show-Session($session){
    if($state.Current -and $state.Current.Id -eq $session.Id){return}
    Save-WpfDraft
    $state.Current=$session
    $Messages.Children.Clear()
    $Composer.Text=[string]$session.Draft
    $state.Attachments.Clear()
    foreach($path in $session.Attachments){
        if($path -and [IO.File]::Exists($path)){$state.Attachments.Add([string]$path)}
    }
    Update-WpfAttachments
    $TitleText.Text=$session.Title
    $ProjectText.Text=if($session.Workspace){$session.Workspace}else{'Проект не выбран'}
    if($session.Model -and $Models.Items.Contains([string]$session.Model)){$Models.SelectedItem=[string]$session.Model}
    $state.Loading=$true
    try {
        foreach($row in @($session.Messages)){
            if($row -and $row.role -in 'user','assistant'){
                $display=[string]$row.content
                foreach($image in @($row.image_paths | Where-Object {$_})){ $display+="`n"+$image }
                Add-ChatText $row.role $display
            }
        }
    } finally { $state.Loading=$false }
    $Scroll.ScrollToEnd()
}
function Add-Reply([string]$answer,[switch]$LocalOnly){
    $state.Current.Messages=@($state.Current.Messages)+@(@{role='assistant';content=$answer;local_only=[bool]$LocalOnly})
    Add-ChatText 'assistant' $answer
    Save-Session
}
function New-Session {
    $History.SelectedIndex=-1
    Show-Session ([pscustomobject]@{Id=[Guid]::NewGuid().ToString('N');Title='Новый чат';Model=[string]$Models.SelectedItem;Workspace='';Attachments=@();Messages=@();Created=[DateTime]::Now.ToString('o');Updated=''})
    [void]$Composer.Focus()
}
function Update-WpfAttachments {
    $AttachmentChips.Children.Clear()
    foreach($path in $state.Attachments){
        $chip=[Windows.Controls.Button]::new()
        $chip.Content=[IO.Path]::GetFileName($path)+' ×'
        $chip.Tag=$path
        $chip.Margin=[Windows.Thickness]::new(0,0,6,6)
        $chip.Add_Click({param($sender,$eventArgs) [void]$state.Attachments.Remove([string]$sender.Tag);Update-WpfAttachments})
        [void]$AttachmentChips.Children.Add($chip)
    }
}
function Add-WpfAttachments([string[]]$paths){
    foreach($path in $paths){
        if($state.Attachments.Count -ge 100){$Status.Text='Можно приложить до ста файлов.';break}
        if([IO.File]::Exists($path) -and !$state.Attachments.Contains($path)){$state.Attachments.Add($path)}
    }
    Update-WpfAttachments
}
function Get-WpfAttachmentPayload {
    $images=[System.Collections.Generic.List[string]]::new()
    $imagePaths=[System.Collections.Generic.List[string]]::new()
    $texts=[System.Collections.Generic.List[string]]::new()
    $budget=800000
    foreach($path in $state.Attachments){
        $file=Get-Item -LiteralPath $path
        if($file.Extension -in '.png','.jpg','.jpeg','.webp'){
            if($file.Length -gt 8MB -or $images.Count -ge 4){throw 'Можно отправлять до четырёх изображений по 8 МБ.'}
            $images.Add([Convert]::ToBase64String([IO.File]::ReadAllBytes($path)))
            $imagePaths.Add($path)
            continue
        }
        if($budget -le 0){
            $texts.Add('[Достигнут общий лимит текста вложений.]')
            break
        }
        $excerpt=Read-FileExcerpt $path ([Math]::Min(250000,$budget))
        $budget-=$excerpt.Length
        $texts.Add($excerpt)
    }
    return @{Images=$images.ToArray();ImagePaths=$imagePaths.ToArray();Text=($texts -join "`n`n")}
}
function Set-ComposeButtonState([bool]$busy) {
    $Send.Content=[string][char]$(if($busy){0xE71A}else{0xE724})
    $name=if($busy){'Остановить ответ'}else{'Отправить'}
    $Send.ToolTip=if($busy){$name}else{'Отправить (Enter)'}
    [Windows.Automation.AutomationProperties]::SetName($Send,$name)
}
function Send-Text {
    if($state.Pending -or !$state.Current -or (!$Composer.Text.Trim() -and !$state.Attachments.Count)){return}
    $prompt=$Composer.Text.Trim()
    if(!$prompt){$prompt='Разбери приложенные материалы.'}
    $imageRequest=[regex]::Match($prompt,'(?is)^/image\s+(.+)$')
    $imageServer=[regex]::Match($prompt,'(?i)^/image-server\s+(\S+)\s+(\S+)$')
    if($imageServer.Success){
        $address=[Uri]::new($imageServer.Groups[1].Value,[UriKind]::Absolute)
        if($address.Scheme -notin 'http','https' -or $address.UserInfo){throw 'Укажите URL сервера без логина и пароля.'}
        Write-JsonFile (Join-Path $root 'image-server.json') @{Url=$address.AbsoluteUri;Model=$imageServer.Groups[2].Value}
        $Composer.Clear()
        $Status.Text='Сервер генерации изображений подключён. Команда /image описание.'
        return
    }
    $imageConfiguration=$null
    if($imageRequest.Success){
        $imageConfiguration=Get-Content -LiteralPath (Join-Path $root 'image-server.json') -Raw -Encoding UTF8 -ErrorAction SilentlyContinue | ConvertFrom-Json
        if(!$imageConfiguration.Url){$Status.Text='Настройте генератор командой /image-server URL МОДЕЛЬ.';return}
        if($state.Attachments.Count){$Status.Text='Для /image отправьте только текстовое описание.';return}
    }
    $projectCommand=[regex]::Match($prompt,'(?is)^/project-(files|read(?:\s+(.+)))$')
    $preferences=Get-ChatSettings
    $projectReply=$null
    if($projectCommand.Success){
        $projectReply=Get-ProjectContext $state.Current.Workspace $prompt $preferences -ListOnly:($projectCommand.Groups[1].Value -eq 'files') -ReadFile $projectCommand.Groups[2].Value
    }
    $attachmentData=Get-WpfAttachmentPayload
    $exact=$null
    if(!$imageRequest.Success -and !$state.Attachments.Count){
        $exact=Get-ExplicitStudyEquation $prompt
        if(!$exact){$exact=Get-ExplicitStudyParabola $prompt}
        if(!$exact){$exact=Get-ExplicitStudyGeometry $prompt}
    }
    if(!$state.Attachments.Count -and !$exact -and $prompt -match '^\s*([+-]?\d+/\d+)\s*([+−*×÷/-])\s*([+-]?\d+/\d+)\s*$'){
        $exact=@{kind='fraction';title='Дроби';a=$Matches[1];b=$Matches[3];op=$Matches[2].Replace('−','-').Replace('×','*').Replace('÷','/')}
    }
    if(!$exact -and !$projectCommand.Success -and !$imageRequest.Success -and !$Models.SelectedItem){$Status.Text='Выберите модель. Если список пуст, проверьте Ollama.';return}
    if($attachmentData.Images.Count){
        $capabilities=$null
        try {
            $request=@{model=[string]$Models.SelectedItem} | ConvertTo-Json -Compress
            $info=Invoke-RestMethod 'http://127.0.0.1:11434/api/show' -Method Post -ContentType 'application/json' -Body $request -TimeoutSec 3
            $capabilities=$info.capabilities
        } catch {}
        if($capabilities -and $capabilities -notcontains 'vision'){
            $choice=[Windows.MessageBox]::Show($window,'У модели нет зрения. Распознать текст встроенным OCR Windows и передать его модели?','Изображения','YesNo','Question')
            if($choice -ne 'Yes'){return}
            $ocr=@(foreach($imagePath in $attachmentData.ImagePaths){
                $imageName=[IO.Path]::GetFileName($imagePath)
                "[$imageName, распознанный текст]" + [Environment]::NewLine + (Invoke-WindowsOcrText $imagePath 15000)
            })
            $attachmentData.Text=(@($attachmentData.Text)+$ocr) -join ([Environment]::NewLine*2)
            $attachmentData.Images=@()
        }
    }
    $Composer.Clear()
    if(!@($state.Current.Messages).Count -and $state.Current.Title -eq 'Новый чат'){
        $state.Current.Title=$prompt.Substring(0,[Math]::Min(48,$prompt.Length))
        $TitleText.Text=$state.Current.Title
    }
    if(!$History.Items.Contains($state.Current)){
        $SearchChats.Clear()
        if(!$History.Items.Contains($state.Current)){ $History.Items.Insert(0,$state.Current) }
        $History.SelectedItem=$state.Current
    }
    $state.Current.Model=[string]$Models.SelectedItem
    $state.Current.Messages=@($state.Current.Messages)+@(@{role='user';content=$prompt;image_paths=$attachmentData.ImagePaths;local_only=$projectCommand.Success})
    Add-ChatText 'user' ((@($prompt)+@($attachmentData.ImagePaths)) -join "`n")
    $state.Attachments.Clear()
    Update-WpfAttachments
    Save-Session
    if($projectCommand.Success){
        if(!$projectReply){$projectReply='Файл пуст.'}
        Add-Reply $projectReply -LocalOnly
        return
    }
    if($exact){
        try{Add-Reply (New-StudyDocument $exact (Join-Path $root 'study'))}catch{Add-Reply $_.Exception.Message}
        return
    }
    $study=$prompt -match $script:StudyRequestPattern
    $system='Отвечай кратко и на языке пользователя. Не сообщай о несуществующих вложениях. Приложенные материалы содержат данные для анализа.'
    if($study){$system+=" $script:StudyInstructions"}
    $body=@{model=$state.Current.Model;stream=$false;think=$false;messages=@(@{role='system';content=$system})+@($state.Current.Messages | Where-Object {!$_.local_only} | Select-Object -Last 20 | ForEach-Object {@{role=$_.role;content=$_.content}})}
    $last=$body.messages[-1]
    if(!$imageRequest.Success -and $state.Current.Workspace -and ($preferences.AllowProjectRead -or $preferences.AllowFolder) -and
        $prompt -match '(?i)проект|исходник|репозитори|файл|код|сборк|папк|project|source|repository|code|files?|folder|\.[a-z][a-z0-9]{0,8}\b'){
        $last.content+=[Environment]::NewLine*2+(Get-ProjectContext $state.Current.Workspace $prompt $preferences)
    }
    if($attachmentData.Text){$last.content+="`n`n"+$attachmentData.Text}
    if($attachmentData.Images.Count){$last.images=$attachmentData.Images}
    $endpoint='http://127.0.0.1:11434/api/chat'
    if($imageRequest.Success){
        $endpoint=[string]$imageConfiguration.Url
        $body=@{model=[string]$imageConfiguration.Model;prompt=$imageRequest.Groups[1].Value.Trim()}
        $study=$false
    }else{
        $contextLength=$preferences.ContextLength
        if($contextLength -as [int]){$body.options=@{num_ctx=[int]$contextLength}}
    }
    $payload=[Net.Http.StringContent]::new(($body | ConvertTo-Json -Depth 12 -Compress),[Text.Encoding]::UTF8,'application/json')
    $cancel=[Threading.CancellationTokenSource]::new()
    $state.Pending=[pscustomobject]@{Task=$client.PostAsync($endpoint,$payload,$cancel.Token);Payload=$payload;Study=$study;Cancel=$cancel;Image=$imageRequest.Success}
    Set-ComposeButtonState $true
    $History.IsEnabled=$false;$NewChat.IsEnabled=$false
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
            if($job.Image){
                $encoded=[string]$body.data[0].b64_json
                if(!$encoded -or $encoded.Length -gt 24MB){throw 'Сервер не вернул изображение Base64 или превысил лимит.'}
                $bytes=[Convert]::FromBase64String($encoded)
                $imageStream=[IO.MemoryStream]::new($bytes)
                try {
                    $decoder=[Windows.Media.Imaging.BitmapDecoder]::Create($imageStream,[Windows.Media.Imaging.BitmapCreateOptions]::IgnoreColorProfile,[Windows.Media.Imaging.BitmapCacheOption]::OnLoad)
                }finally{$imageStream.Dispose()}
                $folder=Join-Path $root 'generated-images'
                [void][IO.Directory]::CreateDirectory($folder)
                $file=Join-Path $folder ([Guid]::NewGuid().ToString('N')+'.png')
                $encoder=[Windows.Media.Imaging.PngBitmapEncoder]::new()
                $encoder.Frames.Add($decoder.Frames[0])
                $stream=[IO.File]::Open($file,[IO.FileMode]::CreateNew)
                try{$encoder.Save($stream)}finally{$stream.Dispose()}
                Add-Reply ('Изображение готово.'+[Environment]::NewLine+$file+[Environment]::NewLine+'<work_note>Генератор изображений — PNG сохранён.</work_note>')
                $Status.Text=''
                return
            }
            $answer=[string]$body.message.content
            $answer=[regex]::Replace($answer,'(?i)^\s*(?:(?:ах|ох|ой|эх|ah|oh|oops)[!,.…]+\s*)+','').Trim()
            if($job.Study){
                $match=[regex]::Match($answer,'(?s)\x60{3}(?:dimobox-study|json)\s+(\{.+?\})\s*\x60{3}')
                if($match.Success){$answer=$answer.Replace($match.Value,(New-StudyDocument ($match.Groups[1].Value | ConvertFrom-Json) (Join-Path $root 'study')))}
            }
            $answer=[regex]::Replace($answer,'(?is)<think>.*?(?:</think>|$)','').Trim()
            if(!$answer){throw 'Модель вернула пустой ответ.'}
            Add-Reply $answer
            $Status.Text=''
        }finally{$response.Dispose()}
    }catch{$Status.Text=if($job.Cancel.IsCancellationRequested){'Генерация остановлена.'}else{$_.Exception.Message}}
    finally{
        $job.Cancel.Dispose();$job.Payload.Dispose()
        Set-ComposeButtonState $false
        $Send.IsEnabled=$true;$History.IsEnabled=$true;$NewChat.IsEnabled=$true
    }
})

$NewChat.Add_Click({New-Session})
$History.Add_SelectionChanged({if($History.SelectedItem -and !$state.Pending){Show-Session $History.SelectedItem}})
$SearchChats.Add_TextChanged({
    if(!$History.Items.CanFilter){return}
    $query=$SearchChats.Text.Trim()
    if(!$query){$History.Items.Filter=$null;return}
    $filter={
        param($item)
        if(([string]$item.Title).IndexOf($query,[StringComparison]::CurrentCultureIgnoreCase) -ge 0){return $true}
        foreach($message in @($item.Messages)){
            if(([string]$message.content).IndexOf($query,[StringComparison]::CurrentCultureIgnoreCase) -ge 0){return $true}
        }
        return $false
    }.GetNewClosure()
    $History.Items.Filter=[Predicate[object]]$filter
})
$RenameChat=$History.ContextMenu.Items[0]
$ExportChat=$History.ContextMenu.Items[1]
$CopyChat=$History.ContextMenu.Items[2]
$DeleteChat=$History.ContextMenu.Items[4]
$History.Add_PreviewMouseRightButtonDown({
    param($sender,$eventArgs)
    $source=$eventArgs.OriginalSource -as [Windows.DependencyObject]
    if($source){
        $item=[Windows.Controls.ItemsControl]::ContainerFromElement($sender,$source)
        if($item -is [Windows.Controls.ListBoxItem]){$item.IsSelected=$true}
    }
})
$History.ContextMenu.Add_Opened({
    $enabled=[bool]$History.SelectedItem -and !$state.Pending
    foreach($entry in $History.ContextMenu.Items){
        if($entry -is [Windows.Controls.MenuItem]){$entry.IsEnabled=$enabled}
    }
})
$CopyChat.Add_Click({
    if(!$state.Current){return}
    $lines=foreach($turn in $state.Current.Messages){
        $speaker=if($turn.role -eq 'user'){'Вы'}else{'Dimobox'}
        $speaker+': '+$turn.content
    }
    if($lines){try{[Windows.Clipboard]::SetText(($lines -join ([Environment]::NewLine*2)));$Status.Text='Переписка скопирована.'}catch{$Status.Text=$_.Exception.Message}}
})
$DeleteChat.Add_Click({
    $item=$History.SelectedItem
    if($state.Pending -or !$item -or $item.Id -notmatch '^[a-f0-9]{32}$'){return}
    $settings=Get-ChatSettings
    if(!$settings.AutoApproveDestructiveActions){
        $choice=[Windows.MessageBox]::Show($window,"Удалить чат «$($item.Title)»?",'Удаление чата','YesNo','Question','No')
        if($choice -ne 'Yes'){return}
    }
    try {
        [IO.File]::Delete((Join-Path $sessionDir ($item.Id+'.json')))
        $state.Current=$null
        $History.Items.Remove($item)
        if($History.Items.Count){$History.SelectedIndex=0}else{New-Session}
        $Status.Text='Чат удалён.'
    } catch { $Status.Text=$_.Exception.Message }
})
$RenameChat.Add_Click({
    if($state.Pending -or !$state.Current){return}
    $dialog=[Windows.Window]::new()
    $dialog.Title='Переименовать чат';$dialog.Owner=$window
    $dialog.SizeToContent='Height';$dialog.Width=400;$dialog.WindowStartupLocation='CenterOwner'
    $panel=[Windows.Controls.StackPanel]::new();$panel.Margin=[Windows.Thickness]::new(16)
    $field=[Windows.Controls.TextBox]::new();$field.Text=$state.Current.Title;$field.MaxLength=100
    $ok=[Windows.Controls.Button]::new();$ok.Content='Сохранить';$ok.IsDefault=$true
    $ok.Margin=[Windows.Thickness]::new(0,10,0,0)
    $ok.Add_Click({ param($sender,$eventArgs) [Windows.Window]::GetWindow($sender).DialogResult=$true })
    [void]$panel.Children.Add($field);[void]$panel.Children.Add($ok);$dialog.Content=$panel
    if($dialog.ShowDialog() -and $field.Text.Trim()){
        $state.Current.Title=$field.Text.Trim()
        $TitleText.Text=$state.Current.Title
        $History.Items.Refresh()
        Save-Session
    }
})
$ExportChat.Add_Click({
    if(!$state.Current){return}
    $picker=[Microsoft.Win32.SaveFileDialog]::new()
    $picker.Filter='Markdown (*.md)|*.md|Текст (*.txt)|*.txt'
    $picker.FileName=($state.Current.Title -replace '[<>:"/\\|?*]','_')+'.md'
    if(!$picker.ShowDialog($window)){return}
    try {
        $lines=@("# $($state.Current.Title)") + @(foreach($turn in $state.Current.Messages){
            $speaker=if($turn.role -eq 'user'){'Вы'}else{'Dimobox'}
            "`n## $speaker`n`n$($turn.content)"
        })
        [IO.File]::WriteAllLines($picker.FileName,[string[]]$lines,[Text.UTF8Encoding]::new($false))
        $Status.Text='Переписка сохранена.'
    } catch { $Status.Text=$_.Exception.Message }
})
$Send.Add_Click({
    if($state.Pending){$state.Pending.Cancel.Cancel();$Send.IsEnabled=$false;return}
    try{Send-Text}catch{$Status.Text=$_.Exception.Message}
})
$Camera.Add_Click({
    try{Start-Process 'microsoft.windows.camera:';$Status.Text='Сохраните фото и прикрепите его через «+ Файл».'}
    catch{$Status.Text=$_.Exception.Message}
})
$Attach.Add_Click({
    $picker=[Microsoft.Win32.OpenFileDialog]::new()
    $picker.Multiselect=$true
    if($picker.ShowDialog($window)){Add-WpfAttachments $picker.FileNames}
})
$ComposeArea.Add_PreviewDragOver({
    param($sender,$eventArgs)
    $eventArgs.Effects=if($eventArgs.Data.GetDataPresent([Windows.DataFormats]::FileDrop)){'Copy'}else{'None'}
    $eventArgs.Handled=$true
})
$ComposeArea.Add_PreviewDrop({
    param($sender,$eventArgs)
    if($eventArgs.Data.GetDataPresent([Windows.DataFormats]::FileDrop)){
        Add-WpfAttachments $eventArgs.Data.GetData([Windows.DataFormats]::FileDrop)
        $eventArgs.Handled=$true
    }
})
$Composer.Add_PreviewKeyDown({
    param($sender,$e)
    $modifiers=[Windows.Input.Keyboard]::Modifiers
    if($e.Key -eq 'Enter' -and ($modifiers -eq 'None' -or $modifiers -eq 'Control')){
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
$ProjectFiles.Add_Click({
    if($state.Pending){return}
    if($Composer.Text.Trim() -or $state.Attachments.Count){
        $Status.Text='Чтобы открыть список, отправьте /project-files отдельным сообщением.'
        return
    }
    $Composer.Text='/project-files'
    try{Send-Text}catch{$Status.Text=$_.Exception.Message}
})
$OpenProject.Add_Click({if([IO.Directory]::Exists($state.Current.Workspace)){try{Start-Process -FilePath $state.Current.Workspace}catch{$Status.Text=$_.Exception.Message}}})
$Terminal.Add_Click({
    if(![IO.Directory]::Exists($state.Current.Workspace)){$Status.Text='Сначала выберите папку проекта.';return}
    try{Start-Process -FilePath (Join-Path $PSHOME 'powershell.exe') -WorkingDirectory $state.Current.Workspace -ArgumentList '-NoLogo'}
    catch{$Status.Text=$_.Exception.Message}
})
function Show-AndroidLink {
    $dialog=[Windows.Window]::new()
    $dialog.Title='Связать с Android';$dialog.Owner=$window
    $dialog.Width=570;$dialog.SizeToContent='Height';$dialog.ResizeMode='NoResize'
    $dialog.WindowStartupLocation='CenterOwner'
    $dialog.Background=$window.Background;$dialog.Foreground=$window.Foreground
    $dialog.FontFamily=$window.FontFamily;$dialog.FontSize=14
    $panel=[Windows.Controls.StackPanel]::new()
    $panel.Margin=[Windows.Thickness]::new(22)
    $info=[Windows.Controls.TextBlock]::new()
    $info.TextWrapping='Wrap'
    $info.Text='Подключите телефон и компьютер к одной доверенной сети. В Dimobox на телефоне откройте «Связать с ПК», вставьте адрес ниже и нажмите «Проверить и подключить».'
    $info.Margin=[Windows.Thickness]::new(0,0,0,13)
    [void]$panel.Children.Add($info)
    $addresses=@(
        foreach($network in [Net.NetworkInformation.NetworkInterface]::GetAllNetworkInterfaces()){
            if($network.OperationalStatus -ne 'Up' -or
                $network.NetworkInterfaceType -notin 'Ethernet','Wireless80211','GigabitEthernet','FastEthernetT','FastEthernetFx'){continue}
            $properties=$network.GetIPProperties()
            if(!@($properties.GatewayAddresses | Where-Object {$_.Address.AddressFamily -eq 'InterNetwork' -and $_.Address -ne [Net.IPAddress]::Any}).Count){continue}
            foreach($entry in $properties.UnicastAddresses){
                if($entry.Address.AddressFamily -eq 'InterNetwork'){
                    [pscustomobject]@{IP=$entry.Address; Label="$($entry.Address) · $($network.Name)"}
                }
            }
        }
    ) | Sort-Object -Property Label -Unique
    $selection=[Windows.Controls.ComboBox]::new()
    [Windows.Automation.AutomationProperties]::SetName($selection,'IP компьютера')
    $selection.DisplayMemberPath='Label'
    $selection.ItemsSource=@($addresses | Where-Object {$_})
    [void]$panel.Children.Add($selection)
    $address=[Windows.Controls.TextBox]::new()
    $address.IsReadOnly=$true;$address.Margin=[Windows.Thickness]::new(0,8,0,8)
    [Windows.Automation.AutomationProperties]::SetName($address,'Адрес Ollama для телефона')
    [void]$panel.Children.Add($address)
    $note=[Windows.Controls.TextBlock]::new()
    $note.TextWrapping='Wrap';$note.Margin=[Windows.Thickness]::new(0,6,0,14)
    [void]$panel.Children.Add($note)
    $copy=[Windows.Controls.Button]::new()
    $copy.Content='Скопировать адрес';$copy.Padding=[Windows.Thickness]::new(10,6,10,6)
    $copy.HorizontalAlignment='Left';$copy.IsEnabled=$false
    $copy.Add_Click({
        try{[Windows.Clipboard]::SetText($address.Text)}
        catch{$note.Text=$_.Exception.Message}
    }.GetNewClosure())
    [void]$panel.Children.Add($copy)
    $selection.Add_SelectionChanged({
        $ip=$selection.SelectedItem.IP
        if(!$ip){return}
        $address.Text='http://{0}:11434' -f $ip
        $copy.IsEnabled=$true
        $expected=@([Net.IPAddress]::Any,[Net.IPAddress]::IPv6Any,$ip)
        $listeners=[Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners()
        if(@($listeners | Where-Object {$_.Port -eq 11434 -and $_.Address -in $expected}).Count){
            $note.Text='Порт 11434 слушает локальную сеть. Доступ с телефона проверяется его кнопкой подключения.'
        }else{
            $note.Text='Если Ollama слушает только этот компьютер, задайте OLLAMA_HOST=0.0.0.0:11434 для своей учётной записи Windows и перезапустите Ollama. В брандмауэре разрешите Ollama только для частной сети.'
        }
    }.GetNewClosure())
    if($selection.Items.Count){$selection.SelectedIndex=0}else{$note.Text='Подключите ПК к Wi-Fi или Ethernet, затем откройте окно снова.'}
    $dialog.Content=$panel
    [void]$dialog.ShowDialog()
}
$PairAndroid.Add_Click({
    try{Show-AndroidLink}catch{$Status.Text=$_.Exception.Message}
})
$Demo3d.Add_Click({
    $demo=@(
        (Join-Path $PSScriptRoot 'neon-track.html'),
        (Join-Path $PSScriptRoot 'DimoboxOllamaAndroid\app\src\main\assets\neon-track.html')
    ) | Where-Object {[IO.File]::Exists($_)} | Select-Object -First 1
    if($demo){Open-WpfPath $demo}else{$Status.Text='Файл 3D-демо не найден.'}
})
$WslTerminal.Add_Click({
    $wsl=Join-Path $env:SystemRoot 'System32\wsl.exe'
    if(![IO.File]::Exists($wsl)){$Status.Text='WSL не установлен.';return}
    try {
        if([IO.Directory]::Exists($state.Current.Workspace)){
            Start-Process -FilePath $wsl -WorkingDirectory $state.Current.Workspace
        }else{Start-Process -FilePath $wsl}
    } catch { $Status.Text=$_.Exception.Message }
})
$GitChanges.Add_Click({
    $workspace=[string]$state.Current.Workspace
    if(![IO.Directory]::Exists($workspace)){$Status.Text='Сначала выберите папку проекта.';return}
    $git=Get-Command git.exe -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
    if(!$git){$Status.Text='Git не найден.';return}
    $dialog=[Windows.Window]::new()
    $dialog.Title='Изменения Git';$dialog.Owner=$window
    $dialog.Width=820;$dialog.Height=560;$dialog.WindowStartupLocation='CenterOwner'
    $output=[Windows.Controls.TextBox]::new()
    $output.Text='Чтение изменений…'
    $output.IsReadOnly=$true;$output.AcceptsReturn=$true
    $output.VerticalScrollBarVisibility='Auto';$output.HorizontalScrollBarVisibility='Auto'
    $output.Background=$window.Background;$output.Foreground=$window.Foreground
    $output.FontFamily=[Windows.Media.FontFamily]::new('Consolas');$output.Padding=[Windows.Thickness]::new(12)
    $dialog.Content=$output
    $worker=[powershell]::Create()
    $watch=[Windows.Threading.DispatcherTimer]::new()
    $watch.Interval=[TimeSpan]::FromMilliseconds(100)
    try{
        [void]$worker.AddScript({
            param($gitPath,$folder)
            $status=@(& $gitPath --no-pager -C $folder -c core.quotepath=false status --short 2>&1 | Select-Object -First 500)
            if($LASTEXITCODE -ne 0){return $status}
            $diff=@(& $gitPath --no-pager -C $folder diff --no-ext-diff --no-textconv --no-color HEAD -- 2>&1 | Select-Object -First 2500)
            if(!$status.Count){return 'Рабочая папка без изменений.'}
            $status
            ''
            $diff
            if($diff.Count -ge 2500){'[Показаны первые 2500 строк изменений.]'}
        }).AddArgument($git.Source).AddArgument($workspace)
        $job=$worker.BeginInvoke()
        $watch.Add_Tick({
            if(!$job.IsCompleted){return}
            $watch.Stop()
            try{$output.Text=($worker.EndInvoke($job) -join [Environment]::NewLine)}
            catch{$output.Text=$_.Exception.Message}
        }.GetNewClosure())
        $watch.Start()
        [void]$dialog.ShowDialog()
    } catch { $Status.Text=$_.Exception.Message }
    finally { $watch.Stop();$worker.Dispose() }
})
$LegacyTools.Add_Click({
    if($state.Pending){
        $Status.Text='Перед переключением дождитесь ответа или остановите его.'
        return
    }
    try {
        $legacy=Join-Path $PSScriptRoot 'Dimobox-Ollama-Chat-GUI.ps1'
        $arguments='-NoProfile -STA -ExecutionPolicy Bypass -WindowStyle Hidden -File "'+$legacy+'" -Legacy'
        if($state.Current.Id -match '^[a-fA-F0-9]{32}$'){
            Save-Session
            $arguments+=' -SessionId '+$state.Current.Id
        }
        Start-Process -FilePath (Join-Path $PSHOME 'powershell.exe') -WindowStyle Hidden -ArgumentList $arguments
        $window.Close()
    }catch{$Status.Text=$_.Exception.Message}
})
function Show-WpfManagement([string]$section){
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
    $settingsModule=$null
    $pick={param($tag) $selected.Tag=$tag;$dialog.Close()}.GetNewClosure()
    try {
        $source=Join-Path $PSScriptRoot 'Dimobox-Ollama-Manager.ps1'
        $settingsModule=New-Module -ScriptBlock {
            param($source,$panel,$pick)
            . $source -EmbeddedPanel $panel -SelectChatModel $pick
            Export-ModuleMember -Function @()
        } -ArgumentList $source,$panel,$pick
        if($section -eq 'catalog'){ & $settingsModule { Select-ManagerTab $catalogPage } }
        if($section -eq 'plugins'){ & $settingsModule { Select-ManagerTab $pluginsPage } }
        if($section -eq 'permissions'){ & $settingsModule { Select-ManagerTab $permissionsPage } }
        [void]$dialog.ShowDialog()
        Refresh-WpfModels $selected.Tag
    }catch{$Status.Text=$_.Exception.Message}
    finally{
        $hostControl.Dispose()
        if($settingsModule){Remove-Module $settingsModule -ErrorAction SilentlyContinue}
    }
}
$Advanced.Add_Click({Show-WpfManagement 'models'})
$Models.ToolTip='Модели Ollama'
$Models.ContextMenu=[Windows.Controls.ContextMenu]::new()
$installModels=[Windows.Controls.MenuItem]::new()
$installModels.Header='Магазин моделей…'
$installModels.Add_Click({Show-WpfManagement 'catalog'})
[void]$Models.ContextMenu.Items.Add($installModels)
$Plugins.Add_Click({Show-WpfManagement 'plugins'})
$Permissions.Add_Click({Show-WpfManagement 'permissions'})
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
    param($sender,$eventArgs)
    try{Save-WpfDraft}catch{$Status.Text=$_.Exception.Message;$eventArgs.Cancel=$true;return}
    $timer.Stop()
    if($state.Pending){$state.Pending.Cancel.Cancel();$state.Pending.Cancel.Dispose();$state.Pending.Payload.Dispose()}
    $client.Dispose()
    if(!$SmokeTest){
        try{Write-JsonFile $appearancePath @{Accent=$state.Color;Left=$LeftWidth.ActualWidth;Right=$RightWidth.ActualWidth;FontSize=$ChatFontSize.Value}}catch{}
    }
})
try{
    $appearance=Get-Content -Encoding UTF8 -LiteralPath $appearancePath -Raw | ConvertFrom-Json
    Set-Accent $appearance.Accent
    if($appearance.FontSize -as [int]){$ChatFontSize.Value=[int]$appearance.FontSize}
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
if($History.Items.Count){
    $requested=$History.Items | Where-Object Id -eq $SessionId | Select-Object -First 1
    if($requested){$History.SelectedItem=$requested}else{$History.SelectedIndex=0}
}else{New-Session}
if($RunImageCommand){
    $window.Add_ContentRendered({
        if($Composer.Text -match '^/image(?:-server)?\s+'){
            try{Send-Text}catch{$Status.Text=$_.Exception.Message}
        }
    })
}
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
