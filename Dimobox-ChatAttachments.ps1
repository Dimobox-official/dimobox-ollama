function Import-PdfLib {
 if($script:PdfLibLoaded){return}
 $required=@('System.Runtime.CompilerServices.Unsafe.dll','System.Buffers.dll','System.Numerics.Vectors.dll','System.Memory.dll','Microsoft.Bcl.HashCode.dll','UglyToad.PdfPig.Tokens.dll','UglyToad.PdfPig.Core.dll','UglyToad.PdfPig.Fonts.dll','UglyToad.PdfPig.Tokenization.dll','UglyToad.PdfPig.DocumentLayoutAnalysis.dll','UglyToad.PdfPig.Package.dll','UglyToad.PdfPig.dll')
 foreach($name in $required){$path=Join-Path $PSScriptRoot $name;if(-not (Test-Path -LiteralPath $path)){throw "Не найдена библиотека чтения PDF: $name"};$null=[System.Reflection.Assembly]::LoadFrom($path)}
 $script:PdfLibLoaded=$true
}
function Read-PdfText([string]$Path,[int]$MaxChars=250000){
 Import-PdfLib
 $document=[UglyToad.PdfPig.PdfDocument]::Open($Path)
 try{$builder=New-Object System.Text.StringBuilder;$count=0;foreach($page in $document.GetPages()){if($count -ge 250 -or $builder.Length -ge $MaxChars){break};$remaining=$MaxChars-$builder.Length;$pageText=[string]$page.Text;if($pageText.Length -gt $remaining){$pageText=$pageText.Substring(0,$remaining)};[void]$builder.AppendLine($pageText);$count++};$text=$builder.ToString().Trim();if(-not $text){return "[В PDF не найден текстовый слой. Похоже, это скан; добавь страницы как изображения и выбери модель со зрением для распознавания.]"};if($document.NumberOfPages -gt $count -or $text.Length -ge $MaxChars){$text+="`n[Извлечено до $MaxChars символов и $count страниц.]"};return $text}finally{$document.Dispose()}
}
function Read-ZipXml([System.IO.Compression.ZipArchive]$Zip,[string]$EntryName){
 $entry=$Zip.GetEntry($EntryName);if(-not $entry){return $null};if($entry.Length -gt 200MB){throw "Часть Office-документа слишком велика для чтения: $EntryName"}
 $stream=$entry.Open();$settings=New-Object System.Xml.XmlReaderSettings;$settings.DtdProcessing=[System.Xml.DtdProcessing]::Prohibit;$settings.XmlResolver=$null
 try{$reader=[System.Xml.XmlReader]::Create($stream,$settings);try{$doc=New-Object System.Xml.XmlDocument;$doc.XmlResolver=$null;$doc.Load($reader);return $doc}finally{$reader.Dispose()}}finally{$stream.Dispose()}
}
function Read-OfficeText([string]$Path,[int]$MaxChars=250000){
 Add-Type -AssemblyName System.IO.Compression.FileSystem
 $zip=[System.IO.Compression.ZipFile]::OpenRead($Path)
 try{
  if($zip.Entries.Count -gt 20000 -or (($zip.Entries|Measure-Object -Property Length -Sum).Sum -gt 2GB)){throw 'Office-файл превышает лимит распакованного содержимого (2 ГБ).'}
  $extension=[System.IO.Path]::GetExtension($Path).ToLowerInvariant();$builder=New-Object System.Text.StringBuilder
  if($extension -eq '.docx'){$doc=Read-ZipXml $zip 'word/document.xml';if($doc){foreach($p in $doc.SelectNodes("//*[local-name()='p']")){$parts=@($p.SelectNodes(".//*[local-name()='t']")|ForEach-Object {$_.InnerText});if($parts.Count){[void]$builder.AppendLine(($parts -join ''))}}}}
  elseif($extension -eq '.pptx'){$slides=@($zip.Entries|Where-Object {$_.FullName -match '^ppt/slides/slide\d+\.xml$'}|Sort-Object {[int]([regex]::Match($_.FullName,'slide(\d+)').Groups[1].Value)});foreach($slide in $slides){$doc=Read-ZipXml $zip $slide.FullName;if($doc){$nodes=@($doc.SelectNodes("//*[local-name()='t']")|ForEach-Object {$_.InnerText});[void]$builder.AppendLine(($nodes -join ' '))}}}
  elseif($extension -eq '.xlsx'){$shared=@();$strings=Read-ZipXml $zip 'xl/sharedStrings.xml';if($strings){$shared=@($strings.SelectNodes("//*[local-name()='si']")|ForEach-Object {$_.InnerText})};$sheets=@($zip.Entries|Where-Object {$_.FullName -match '^xl/worksheets/sheet\d+\.xml$'}|Sort-Object {[int]([regex]::Match($_.FullName,'sheet(\d+)').Groups[1].Value)});foreach($sheet in $sheets){$doc=Read-ZipXml $zip $sheet.FullName;if($doc){foreach($row in $doc.SelectNodes("//*[local-name()='row']")){$cells=New-Object System.Collections.Generic.List[string];foreach($cell in $row.SelectNodes("./*[local-name()='c']")){$v=$cell.SelectSingleNode("./*[local-name()='v']");$value=if($cell.GetAttribute('t') -eq 's' -and $v -and [int]$v.InnerText -lt $shared.Count){$shared[[int]$v.InnerText]}elseif($v){$v.InnerText}else{''};$cells.Add([string]$value)};if($cells.Count){[void]$builder.AppendLine(($cells -join "`t"))}}}}}
  $text=$builder.ToString().Trim();if(-not $text){return "[В $([IO.Path]::GetExtension($Path)) не удалось извлечь текст.]"};if($text.Length -gt $MaxChars){$text=$text.Substring(0,$MaxChars)+"`n[Текст документа ограничен $MaxChars символами.]"};return $text
 }finally{$zip.Dispose()}
}

function Read-LargeTextExcerpt([string]$Path,[int]$MaxChars=250000){
    $info=Get-Item -LiteralPath $Path
    $stream=[IO.File]::Open($Path,[IO.FileMode]::Open,[IO.FileAccess]::Read,[IO.FileShare]::ReadWrite)
    try{
        $first=$stream.ReadByte();$second=$stream.ReadByte()
        $encoding=[Text.Encoding]::UTF8
        if($first -eq 255 -and $second -eq 254){$encoding=[Text.Encoding]::Unicode}
        if($first -eq 254 -and $second -eq 255){$encoding=[Text.Encoding]::BigEndianUnicode}
        $sampleSize=[Math]::Max(8,[int][Math]::Floor(($MaxChars-150)/3))
        $bytesPerUnit=if($encoding -eq [Text.Encoding]::UTF8){1}else{2}
        $last=[Math]::Max(0L,$stream.Length-([long]$sampleSize+1)*$bytesPerUnit)
        $samples=foreach($part in 0..2){
            $offset=[long][Math]::Floor($last*$part/2)
            if($encoding -ne [Text.Encoding]::UTF8){$offset-=$offset%2}
            $stream.Position=$offset
            $reader=[IO.StreamReader]::new($stream,$encoding,($offset -eq 0),4096,$true)
            try{
                if($offset -gt 0){[void]$reader.Read()}
                $buffer=[char[]]::new($sampleSize)
                $count=$reader.ReadBlock($buffer,0,$buffer.Length)
                '[Смещение {0} байт]{1}{2}' -f $offset,[Environment]::NewLine,[string]::new($buffer,0,$count)
            }finally{$reader.Dispose()}
        }
        '--- {0} ({1} байт, выборка) ---{2}{3}' -f $info.Name,$info.Length,[Environment]::NewLine,($samples -join ([Environment]::NewLine*2))
    }finally{$stream.Dispose()}
}
function Invoke-WindowsOcrText([string]$Path,[int]$MaxChars=60000){
 Add-Type -AssemblyName System.Runtime.WindowsRuntime -ErrorAction Stop
 $null=[Windows.Storage.StorageFile, Windows.Storage, ContentType=WindowsRuntime];$null=[Windows.Media.Ocr.OcrEngine, Windows.Foundation, ContentType=WindowsRuntime];$null=[Windows.Foundation.IAsyncOperation`1, Windows.Foundation, ContentType=WindowsRuntime];$null=[Windows.Graphics.Imaging.SoftwareBitmap, Windows.Foundation, ContentType=WindowsRuntime];$null=[Windows.Storage.Streams.RandomAccessStream, Windows.Storage.Streams, ContentType=WindowsRuntime]
 $engine=[Windows.Media.Ocr.OcrEngine]::TryCreateFromUserProfileLanguages();if(-not $engine){throw 'Windows не нашла установленный языковой пакет для распознавания текста. Добавь русский или английский пакет распознавания в параметрах Windows.'}
 $awaiterMethod=$null;foreach($method in [WindowsRuntimeSystemExtensions].GetMember('GetAwaiter')){if($method.GetParameters().Count -eq 1 -and $method.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1'){$awaiterMethod=$method;break}};if(-not $awaiterMethod){throw 'Компонент OCR Windows недоступен.'}
 function Wait-OcrAsync($AsyncTask,$ResultType){$waiter=$awaiterMethod.MakeGenericMethod($ResultType).Invoke($null,@($AsyncTask));return $waiter.GetResult()}
 $fileStream=$null;$bitmap=$null
 try{$fullPath=[System.IO.Path]::GetFullPath($Path);$file=Wait-OcrAsync ([Windows.Storage.StorageFile]::GetFileFromPathAsync($fullPath)) ([Windows.Storage.StorageFile]);$fileStream=Wait-OcrAsync ($file.OpenAsync([System.Windows.Storage.FileAccessMode]::Read)) ([Windows.Storage.Streams.IRandomAccessStream]);$decoder=Wait-OcrAsync ([Windows.Graphics.Imaging.BitmapDecoder]::CreateAsync($fileStream)) ([Windows.Graphics.Imaging.BitmapDecoder]);$bitmap=Wait-OcrAsync ($decoder.GetSoftwareBitmapAsync()) ([Windows.Graphics.Imaging.SoftwareBitmap]);if([math]::Max($bitmap.PixelWidth,$bitmap.PixelHeight) -gt $engine.MaxImageDimension){throw 'Изображение слишком большое для встроенного OCR Windows; уменьши его размер и попробуй снова.'};$result=Wait-OcrAsync ($engine.RecognizeAsync($bitmap)) ([Windows.Media.Ocr.OcrResult]);$text=[string]$result.Text;if($text.Length -gt $MaxChars){$text=$text.Substring(0,$MaxChars)+'`n[Распознанный текст изображения сокращён по лимиту.]'};return $text}finally{if($bitmap){$bitmap.Dispose()};if($fileStream){$fileStream.Dispose()}}
}
function Read-FileExcerpt([string]$Path,[int]$MaxChars=250000){
 $info=Get-Item -LiteralPath $Path
 $extension=$info.Extension.ToLowerInvariant()
 if($extension -in @('.png','.jpg','.jpeg','.webp')){return "[Изображение прикреплено: $($info.Name). Модель может видеть изображение либо получить распознанный текст, если просмотр изображений не поддерживается.]"}
 if($extension -eq '.pdf'){if($info.Length -gt 200MB){try{$text=Read-PdfText $Path ([math]::Min($MaxChars,60000));return "--- PDF $($info.Name) ($([math]::Round($info.Length/1MB,1)) МБ; извлечён сокращённый текст) ---`n$text"}catch{return "[PDF $($info.Name) весит $([math]::Round($info.Length/1MB,1)) МБ и не прочитался: $($_.Exception.Message)]"}};try{$text=Read-PdfText $Path $MaxChars;return "--- PDF $($info.Name) ---`n$text"}catch{return "[Не удалось прочитать PDF $($info.Name): $($_.Exception.Message)]"}}
 if($extension -in @('.docx','.pptx','.xlsx')){if($info.Length -gt 50MB){try{$text=Read-OfficeText $Path ([math]::Min($MaxChars,60000));return "--- Office $($info.Name) ($([math]::Round($info.Length/1MB,1)) МБ; извлечён сокращённый текст) ---`n$text"}catch{return "[Office-файл $($info.Name) весит $([math]::Round($info.Length/1MB,1)) МБ и не прочитался: $($_.Exception.Message)]"}};try{$text=Read-OfficeText $Path $MaxChars;return "--- Office $($info.Name) ---`n$text"}catch{return "[Не удалось прочитать Office-файл $($info.Name): $($_.Exception.Message)]"}}
 $allowed=@('.txt','.md','.csv','.json','.xml','.html','.htm','.log','.ps1','.py','.js','.ts','.tsx','.jsx','.cs','.java','.kt','.go','.rs','.cpp','.h','.c','.css','.yaml','.yml','.ini','.config','.sql','.toml','.sh','.bat','.psm1','.rtf')
 if($extension -in '.zip','.apk','.jar','.aab'){
  $summary="[$extension, $($info.Name), $($info.Length) байт]"
  if($info.Length -gt 128MB){return "$summary Показаны метаданные большого архива."}
  Add-Type -AssemblyName System.IO.Compression.FileSystem
  try{
   $archive=[IO.Compression.ZipFile]::OpenRead($Path)
   try{
    $entries=($archive.Entries | Select-Object -First 24 | ForEach-Object {$_.FullName -replace '[\x00-\x1f]',' '}) -join [Environment]::NewLine
    return "$summary Записей: $($archive.Entries.Count)."+[Environment]::NewLine+$entries
   }finally{$archive.Dispose()}
  }catch{return "$summary Список записей недоступен."}
 }
 if($allowed -notcontains $extension){
  $summary="[$extension, $($info.Name), $($info.Length) байт]"
  if($extension -in '.exe','.dll'){
   try{
    $version=[Diagnostics.FileVersionInfo]::GetVersionInfo($Path)
    if($version.ProductName -or $version.FileVersion){return "$summary Продукт: $($version.ProductName). Версия файла: $($version.FileVersion)."}
   }catch{}
  }
  return "$summary Доступны метаданные файла."
 }
 if($info.Length -gt 2MB -and $MaxChars -ge 260){return Read-LargeTextExcerpt $Path $MaxChars}
 $reader=New-Object System.IO.StreamReader($Path,$true);try{$chars=New-Object char[] $MaxChars;$n=$reader.Read($chars,0,$chars.Length);$text=[System.String]::new($chars,0,$n);if(-not $reader.EndOfStream){$text+="`n[Показан фрагмент файла; лимит $MaxChars символов]"};return "--- $($info.Name) ---`n$text"}finally{$reader.Dispose()}
}

function Get-ProjectReadRoot([string]$Root,$Settings){
    if(![IO.Directory]::Exists($Root)){throw 'Выберите доступную папку проекта.'}
    $full=[IO.Path]::GetFullPath($Root)
    if($Settings.AllowFolder){
        if(![IO.Directory]::Exists([string]$Settings.AllowedFolder)){throw 'Разрешённая папка недоступна.'}
        $allowed=[IO.Path]::GetFullPath([string]$Settings.AllowedFolder).TrimEnd('\')+'\'
        if(!($full.TrimEnd('\')+'\').StartsWith($allowed,[StringComparison]::OrdinalIgnoreCase)){
            throw 'Папка проекта находится вне разрешённой папки.'
        }
    }elseif(!$Settings.AllowProjectRead){
        throw 'Включите «Разрешить чтение выбранной в чате папки проекта» в разделе «Разрешения».'
    }
    for($current=[IO.DirectoryInfo]::new($full);$current;$current=$current.Parent){
        if(($current.Attributes -band [IO.FileAttributes]::ReparsePoint) -and
            (Get-Item -LiteralPath $current.FullName -Force).LinkType -in 'Junction','SymbolicLink'){
            throw 'Папка проекта проходит через символическую ссылку или junction.'
        }
    }
    return $full.TrimEnd('\')+'\'
}
function Get-ProjectTextFiles([string]$Root){
    $suffixes='.txt','.md','.csv','.json','.xml','.html','.htm','.log','.ps1','.psm1','.py','.js','.ts','.tsx','.jsx','.cs','.java','.kt','.go','.rs','.cpp','.h','.c','.css','.yaml','.yml','.ini','.config','.sql','.toml','.sln','.csproj','.props','.targets','.xaml','.vue','.swift','.rb','.php','.sh','.bat','.gradle','.kts','.pdf','.docx','.pptx','.xlsx'
    $skip='.git','.vs','.idea','.gradle','bin','obj','node_modules','venv','.venv','dist','build','packages','target','__pycache__'
    $pending=[Collections.Generic.Queue[string]]::new()
    $pending.Enqueue($Root)
    $remaining=3000
    while($pending.Count -and $remaining -gt 0){
        $folder=$pending.Dequeue()
        foreach($item in Get-ChildItem -LiteralPath $folder -ErrorAction SilentlyContinue){
            if($remaining-- -le 0){break}
            if(($item.Attributes -band [IO.FileAttributes]::ReparsePoint) -and $item.LinkType -in 'Junction','SymbolicLink'){continue}
            if($item.PSIsContainer){
                if($item.Name -notin $skip){$pending.Enqueue($item.FullName)}
            }elseif($item.Extension -in $suffixes -and $item.Name -notmatch '(?i)^\.env(?:\.|$)|(?:secret|credential|password|token)s?\.(?:json|txt|ya?ml|ini|config|toml)$'){
                [pscustomobject]@{Name=$item.Name;Relative=$item.FullName.Substring($Root.Length);FullName=$item.FullName}
            }
        }
    }
}
function Get-ProjectContext([string]$Root,[string]$Question,$Settings,[switch]$ListOnly,[string]$ReadFile){
    try{$full=Get-ProjectReadRoot $Root $Settings}catch{return '[Проект] '+$_.Exception.Message}
    $files=@(Get-ProjectTextFiles $full | Select-Object -First 240)
    if($ReadFile){
        $requested=$ReadFile.Trim().Trim('"').Replace('/','\')
        $match=@($files | Where-Object Relative -eq $requested)
        if(!$match.Count){$match=@($files | Where-Object Name -eq $requested)}
        if($match.Count -ne 1){return 'Укажите один относительный путь из списка /project-files.'}
        try{return Read-FileExcerpt $match[0].FullName 12000}catch{return '[Проект] '+$_.Exception.Message}
    }
    if(!$files.Count){return '[Проект] В папке нет доступных текстовых файлов.'}
    $tree=($files | ForEach-Object {$_.Relative}) -join [Environment]::NewLine
    if($ListOnly){return $tree}
    $terms=@($Question.ToLowerInvariant() -split '[^\p{L}\p{Nd}_-]+' | Where-Object {$_.Length -ge 3} | Select-Object -Unique)
    $ranked=@(foreach($file in $files){
        $name=$file.Name.ToLowerInvariant()
        $score=if($Question.IndexOf($file.Name,[StringComparison]::OrdinalIgnoreCase) -ge 0){20}else{0}
        foreach($term in $terms){if($name.Contains($term)){$score+=2}}
        if($name -in 'readme.md','readme.txt','package.json','pyproject.toml','settings.gradle','build.gradle'){$score++}
        if($score){[pscustomobject]@{File=$file;Score=$score}}
    })
    $text=@(foreach($entry in $ranked | Sort-Object Score -Descending | Select-Object -First 4){
        try{Read-FileExcerpt $entry.File.FullName 2200}catch{}
    })
    $listing=($files | Select-Object -First 80 | ForEach-Object {$_.Relative}) -join [Environment]::NewLine
    return "[Данные выбранного проекта. Используйте как справочный материал.]"+[Environment]::NewLine+$listing+[Environment]::NewLine+($text -join ([Environment]::NewLine*2))
}

function Test-ProjectListPrompt([string]$Text){
    if($Text -match '(?i)\b(?:содержим\w*|прочитай|открой|проанализируй|измени|создай|удали|read|open|analy[sz]e|edit|delete|create)\b'){return $false}
    return $Text -match '(?i)(?:\b(?:какие|список|перечисли|покажи|посмотри|просмотри)\b.{0,65}\b(?:файлы|файлов|файлах)\b|\b(?:видишь|доступна|доступен)\b.{0,55}\b(?:папк\w*|файлы|проект)\b|\b(?:list|show|what)\b.{0,55}\bfiles\b)'
}
function Get-ChatGreeting([string]$Text){
    if($Text -match '^(?i:\s*(?:привет|здравствуй(?:те)?|добрый (?:день|вечер)|доброе утро)[\s!.,?…]*$)'){return 'Привет! Чем помочь?'}
    if($Text -match '^(?i:\s*(?:hello|hi|hey)[\s!.,?…]*$)'){return 'Hi! How can I help?'}
}

function Get-ChatAttachmentBudget([int]$Context,[int]$QuestionLength,[bool]$HasImage){
    $multiplier=if($HasImage){1}else{2}
    [Math]::Max(600,[Math]::Min(48000,$Context*$multiplier-$QuestionLength-640))
}
function Get-ChatAttachmentText([string[]]$Paths,[int]$Budget){
    if(!$Paths.Count){return @{Text='';Count=0;Limit=0}}
    $limit=[Math]::Max(16,[Math]::Min(24000,[int][Math]::Floor($Budget/$Paths.Count)-70))
    $builder=[Text.StringBuilder]::new()
    $count=0
    foreach($path in $Paths){
        $available=$Budget-$builder.Length
        if($available -lt 100){break}
        try{$excerpt=Read-FileExcerpt $path ([Math]::Min($limit,$available))}
        catch{$excerpt='[Не удалось прочитать файл '+[IO.Path]::GetFileName($path)+']'}
        [void]$builder.AppendLine($excerpt.Substring(0,[Math]::Min($excerpt.Length,$available-2)))
        $count++
    }
    @{Text=$builder.ToString();Count=$count;Limit=$limit}
}
function New-ChatAttachmentNote($Bundle,[int]$Total,[int]$Context){
    if($Total -lt 1){return ''}
    [Environment]::NewLine*2+('<work_note>Текстовых вложений в запросе: {0} из {1}. Выдержка до {2} символов на файл. Контекст: {3} токенов.</work_note>' -f $Bundle.Count,$Total,$Bundle.Limit,$Context)
}

function Set-DimoboxChatIdentity {
    try {
        if(!('DimoboxChatShell' -as [type])){
            Add-Type -TypeDefinition @"
using System.Runtime.InteropServices;
public static class DimoboxChatShell {
    [DllImport("shell32.dll", CharSet = CharSet.Unicode)]
    public static extern int SetCurrentProcessExplicitAppUserModelID(string appId);
}
"@
        }
        [void][DimoboxChatShell]::SetCurrentProcessExplicitAppUserModelID('Dimobox.Ollama.Chat')
    }catch{}
}

function Find-ProjectAgentFile([string]$Folder,[string]$Path) {
    if(!$Path -or $Path.Length -gt 300 -or $Path -match '[:\x00-\x1f]|(^|[\\/])\.\.([\\/]|$)' -or [IO.Path]::IsPathRooted($Path)){
        throw 'Expected a relative project path.'
    }
    $entry=Get-ProjectTextFiles $Folder | Where-Object Relative -eq $Path.Replace('/','\') | Select-Object -First 1
    if(!$entry){throw 'File not found in the accessible project files.'}
    $entry
}
function Read-ProjectEditSnapshot([IO.Stream]$Stream) {
    if($Stream.Length -gt 256KB){throw 'Предпросмотр правок поддерживает файлы до 256 КБ.'}
    $hash=(Get-FileHash -InputStream $Stream -Algorithm SHA256).Hash
    $Stream.Position=0
    $bom=$Stream.Length -ge 3 -and $Stream.ReadByte() -eq 239 -and $Stream.ReadByte() -eq 187 -and $Stream.ReadByte() -eq 191
    $Stream.Position=if($bom){3}else{0}
    $encoding=[Text.UTF8Encoding]::new($false,$true)
    $reader=[IO.StreamReader]::new($Stream,$encoding,$false,4096,$true)
    try{$text=$reader.ReadToEnd()}finally{$reader.Dispose()}
    if($text.Contains([char]0)){throw 'Файл не является текстом UTF-8.'}
    [pscustomobject]@{Hash=$hash;Text=$text;Bom=$bom}
}
function Get-ProjectEditPosition([string]$Text,[string]$Before,[string]$After){
    if(!$Before -or $Before -ceq $After -or $Before.Length -gt 8000 -or $After.Length -gt 8000 -or
       $Before.Contains([char]0) -or $After.Contains([char]0)){throw 'Provide different original and replacement text, up to 8000 characters each.'}
    $index=$Text.IndexOf($Before,[StringComparison]::Ordinal)
    if($index -lt 0 -or $Text.IndexOf($Before,$index+1,[StringComparison]::Ordinal) -ge 0){
        throw 'Original text must match exactly once. Read the file and supply more specific context.'
    }
    $index
}
function New-ProjectEditProposal([string]$Workspace,$Arguments,$Prefs) {
    if(!$Prefs.AllowProjectEdit){throw 'Project editing is disabled in Agent permissions.'}
    $folder=Get-ProjectReadRoot $Workspace $Prefs
    $entry=Find-ProjectAgentFile $folder ([string]$Arguments.path)
    if([IO.Path]::GetExtension($entry.FullName) -in '.pdf','.docx','.pptx','.xlsx'){throw 'Only UTF-8 text files can be edited.'}
    if($Arguments.before -isnot [string] -or $Arguments.after -isnot [string]){throw 'The original and replacement must be text.'}
    $stream=[IO.File]::Open($entry.FullName,[IO.FileMode]::Open,[IO.FileAccess]::Read,[IO.FileShare]::Read)
    try{$snapshot=Read-ProjectEditSnapshot $stream}finally{$stream.Dispose()}
    $before=$Arguments.before
    $after=$Arguments.after
    if($snapshot.Text.Contains([Environment]::NewLine)){
        $before=[regex]::Replace($before,'\r?\n',[Environment]::NewLine)
        $after=[regex]::Replace($after,'\r?\n',[Environment]::NewLine)
    }
    [void](Get-ProjectEditPosition $snapshot.Text $before $after)
    [pscustomobject]@{Workspace=$folder;Path=$entry.Relative;Hash=$snapshot.Hash;Before=$before;After=$after;Applied=$false}
}
function Save-ApprovedProjectEdit([string]$Workspace,$Edit,$Prefs){
    if(!$Prefs.AllowProjectEdit){throw 'Включите запись в «Разрешениях агента».'}
    $folder=Get-ProjectReadRoot $Workspace $Prefs
    if($folder -ine $Edit.Workspace -or $Edit.Applied){throw 'Эта правка недоступна для выбранного проекта.'}
    $entry=Find-ProjectAgentFile $folder ([string]$Edit.Path)
    if([IO.Path]::GetExtension($entry.FullName) -in '.pdf','.docx','.pptx','.xlsx'){throw 'Only UTF-8 text files can be edited.'}
    $stream=[IO.File]::Open($entry.FullName,[IO.FileMode]::Open,[IO.FileAccess]::Read,([IO.FileShare]::Read -bor [IO.FileShare]::Delete))
    $temp=$entry.FullName+'.dimobox-'+[Guid]::NewGuid().ToString('N')+'.tmp'
    $backup=$temp.Substring(0,$temp.Length-4)+'.bak'
    try {
        $snapshot=Read-ProjectEditSnapshot $stream
        if($snapshot.Hash -ne $Edit.Hash){throw 'Файл изменился после предпросмотра. Попросите агента подготовить новую правку.'}
        $before=[string]$Edit.Before
        $after=[string]$Edit.After
        $index=Get-ProjectEditPosition $snapshot.Text $before $after
        $updated=$snapshot.Text.Substring(0,$index)+$after+$snapshot.Text.Substring($index+$before.Length)
        [IO.File]::WriteAllText($temp,$updated,[Text.UTF8Encoding]::new($snapshot.Bom,$true))
        [IO.File]::Replace($temp,$entry.FullName,$backup)
        $Edit.Applied=$true
        return $backup
    }finally{
        $stream.Dispose()
        if([IO.File]::Exists($temp)){[IO.File]::Delete($temp)}
    }
}
