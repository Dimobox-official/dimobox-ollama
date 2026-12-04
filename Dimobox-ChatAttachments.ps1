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
 $info=Get-Item -LiteralPath $Path;$sampleCount=16;$charsPerSample=[math]::Max(1024,[math]::Floor($MaxChars/$sampleCount));$stream=$null;$reader=$null
 try{
  $stream=[System.IO.File]::Open($Path,[System.IO.FileMode]::Open,[System.IO.FileAccess]::Read,[System.IO.FileShare]::ReadWrite)
  $head=New-Object byte[] 4;$headRead=$stream.Read($head,0,$head.Length);$encoding=[System.Text.Encoding]::UTF8
  if($headRead -ge 2 -and $head[0] -eq 0xFF -and $head[1] -eq 0xFE){$encoding=[System.Text.Encoding]::Unicode}elseif($headRead -ge 2 -and $head[0] -eq 0xFE -and $head[1] -eq 0xFF){$encoding=[System.Text.Encoding]::BigEndianUnicode}
  $builder=New-Object System.Text.StringBuilder;[void]$builder.AppendLine("--- $($info.Name) ($([math]::Round($info.Length/1GB,2)) ГБ; выборка из разных частей файла) ---")
  for($i=0;$i -lt $sampleCount -and $builder.Length -lt $MaxChars;$i++){
   $offset=if($info.Length -le 1MB){0L}else{[long][math]::Floor(($info.Length-$charsPerSample*2)*($i/($sampleCount-1)))}
   if($encoding -eq [System.Text.Encoding]::Unicode -or $encoding -eq [System.Text.Encoding]::BigEndianUnicode){$offset=$offset-($offset%2)}
   $stream.Position=[math]::Max(0L,$offset);$reader=New-Object System.IO.StreamReader($stream,$encoding,$false,4096,$true);$reader.DiscardBufferedData()
   $remaining=[math]::Min($charsPerSample,$MaxChars-$builder.Length);$buffer=New-Object char[] $remaining;$read=$reader.Read($buffer,0,$buffer.Length);$reader.Dispose();$reader=$null
   if($read -gt 0){$percent=if($info.Length){[math]::Round(100*$offset/$info.Length,1)}else{0};[void]$builder.AppendLine("`n[Фрагмент около $percent% файла]");[void]$builder.Append($buffer,0,$read)}
  }
  [void]$builder.AppendLine("`n[В модель передана ограниченная выборка, не весь файл. Для точного разбора укажи нужный диапазон, раздел или ключевые слова.]");return $builder.ToString()
 }finally{if($reader){$reader.Dispose()};if($stream){$stream.Dispose()}}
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
 if($allowed -notcontains $extension){return "[Файл прикреплён: $($info.Name), $([math]::Round($info.Length/1MB,2)) МБ. Этот формат пока не преобразуется в текст.]"}
 if($info.Length -gt 500MB){return Read-LargeTextExcerpt $Path $MaxChars}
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
