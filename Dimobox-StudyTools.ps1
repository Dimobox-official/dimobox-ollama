$script:StudyRequestPattern='(?i)дроб|уравнени|вектор|черт[её]ж|диаграм|таблиц|рисунок|нарисуй|сочинени|доклад|презентаци|эйлер|essay|report|presentation|euler|разбор.{0,30}предложени|синтаксическ|fraction|equation|vector|geometry|diagram|chart|table|drawing|sentence.{0,20}(parse|analysis)'
$script:StudyInstructions='Return study artifacts in a single fenced dimobox-study JSON block. Include kind and title. table: rows as arrays of cells, the first row is headings; chart: matching labels and values arrays and style bar,line,pie; geometry: points as [x,y] pairs for a closed polygon, optional labels; drawing: paths as arrays of [x,y] pairs; fraction: a,b as strings such as 2/3 and op +,-,*,/; equation: solve ax+b=c, fields a,b,c as integer or fraction strings; vector: a,b arrays of 2 or 3 integer or fraction coordinates and op +,-,dot; sentence: words in original order, marks (subject,predicate,modifier,object,adverb,none), and links as objects from,to,label with the question above the arrow, zero-based indices. euler: sets as 2 or 3 set names (overlapping circles). document for essays/reports and slides for presentations: sections as objects heading,text; all sections must have real text. Use any attached plan as the source for sections. Copy all given inputs. Leave unsupported or unclear questions as ordinary text. The application calculates the result.'

function Get-ExplicitStudyEquation([string]$Text) {
    $pattern='(?i)^(?:(?:реши(?:те)?\s+уравнение|solve(?:\s+the\s+equation)?)\s*[:：]?\s*)?([+-]?\s*(?:\d{1,12}(?:/\d{1,12})?)?)\s*[xх](?:\s*([+-])\s*(\d{1,12}(?:/\d{1,12})?))?\s*=\s*([+-]?\s*\d{1,12}(?:/\d{1,12})?)\s*[.!?]?$'
    $equation=[regex]::Match($Text.Trim().Replace('−','-'),$pattern)
    if(!$equation.Success){return}
    $a=$equation.Groups[1].Value -replace '\s',''
    if($a -in @('','+')){$a='1'}elseif($a -eq '-'){$a='-1'}
    $b=if($equation.Groups[3].Success){$equation.Groups[2].Value+$equation.Groups[3].Value}else{'0'}
    return @{kind='equation';title=(L 'Линейное уравнение' 'Linear equation');a=$a;b=$b;c=($equation.Groups[4].Value -replace '\s','')}
}

function Get-ExplicitStudyParabola([string]$Text) {
    $expression=$Text.ToLowerInvariant().Replace('²','^2').Replace('−','-').Replace('х','x').Replace('у','y') -replace '\s',''
    $match=[regex]::Match($expression,'y=([+-]?(?:\d{1,5}(?:[.,]\d{1,6})?)?)\*?x\^2(?:([+-](?:\d{1,5}(?:[.,]\d{1,6})?)?)\*?x)?([+-]\d{1,5}(?:[.,]\d{1,6})?)?(?=[.!?;]?$)')
    if(!$match.Success){return}
    $a,$b,$c=@(foreach($i in 1..3){
        $part=$match.Groups[$i].Value.Replace(',','.')
        if(!$part){if($i -eq 1){1.0}else{0.0}}
        elseif($part -eq '+'){1.0}elseif($part -eq '-'){-1.0}
        else{[double]::Parse($part,[Globalization.CultureInfo]::InvariantCulture)}
    })
    if($a -eq 0){return}
    $vertex=-$b/(2*$a)
    $height=$a*$vertex*$vertex+$b*$vertex+$c
    $points=@(foreach($i in -26..26){$x=$vertex+$i/5.0; ,@($x,($a*$x*$x+$b*$x+$c))})
    @{kind='drawing'; title=$match.Value; paths=(,$points); axes=$true; caption=(L 'Вершина' 'Vertex') + (' ({0:0.######}; {1:0.######})' -f $vertex,$height)}
}

function Get-ExplicitStudyGeometry([string]$Text) {
    if($Text -notmatch '(?i)черт[её]ж|нарисуй|треугольник|многоугольник|geometry|diagram|draw|triangle|polygon'){return}
    $matchesFound=[regex]::Matches($Text,'(?i)(?<![\p{L}\p{N}])([\p{L}][\p{L}\p{N}]{0,5})\s*\(\s*([+-]?\d+(?:\.\d+)?)\s*[,;]\s*([+-]?\d+(?:\.\d+)?)\s*\)')
    if($matchesFound.Count -lt 3 -or $matchesFound.Count -gt 20){return}
    $labels=@($matchesFound | ForEach-Object {$_.Groups[1].Value})
    if(@($labels | Sort-Object -Unique).Count -ne $labels.Count){return}
    $points=@(foreach($point in $matchesFound){
        ,@([double]::Parse($point.Groups[2].Value,[Globalization.CultureInfo]::InvariantCulture),
           [double]::Parse($point.Groups[3].Value,[Globalization.CultureInfo]::InvariantCulture))
    })
    return @{kind='geometry';title=(L 'Чертёж по координатам' 'Coordinate drawing');points=$points;labels=$labels}
}

function New-StudyFraction([System.Numerics.BigInteger]$N,[System.Numerics.BigInteger]$D) {
    if ($D.IsZero) { throw 'Denominator cannot be zero.' }
    $g = [System.Numerics.BigInteger]::GreatestCommonDivisor($N,$D)
    if ($D.Sign -lt 0) { $g = -$g }
    @{ N = [System.Numerics.BigInteger]::Divide($N,$g); D = [System.Numerics.BigInteger]::Divide($D,$g) }
}
function ConvertTo-StudyFraction($Value) {
    $valueText = ([string]$Value).Trim()
    if ($valueText -notmatch '^[+-]?\d{1,12}(?:/[+-]?\d{1,12})?$') { throw 'Use integers or fractions a/b.' }
    $parts = $valueText.Split('/')
    $denominator = if ($parts.Count -eq 2) { [System.Numerics.BigInteger]::Parse($parts[1]) } else { 1 }
    New-StudyFraction ([System.Numerics.BigInteger]::Parse($parts[0])) $denominator
}
function Format-StudyFraction($Fraction) {
    if ($Fraction.D -eq 1) { return [string]$Fraction.N }
    '{0}/{1}' -f $Fraction.N,$Fraction.D
}
function Invoke-StudyFraction($A,$B,[string]$Op) {
    switch ($Op) {
        '+' { New-StudyFraction ($A.N*$B.D+$B.N*$A.D) ($A.D*$B.D) }
        '-' { New-StudyFraction ($A.N*$B.D-$B.N*$A.D) ($A.D*$B.D) }
        '*' { New-StudyFraction ($A.N*$B.N) ($A.D*$B.D) }
        '/' { New-StudyFraction ($A.N*$B.D) ($A.D*$B.N) }
        default { throw 'Unknown operation.' }
    }
}
function Get-StudyNumber($Value) {
    $number=0.0
    if (![double]::TryParse([string]$Value,[Globalization.NumberStyles]::Float,[Globalization.CultureInfo]::InvariantCulture,[ref]$number) -or
        [double]::IsNaN($number) -or [math]::Abs($number) -gt 1e9) { throw 'Number is out of range.' }
    $number
}
function Write-StudyText($Graphics,$Brush,$Font,[string]$Text,[int]$X,[int]$Y,[int]$Width=810) {
    $format=[Drawing.StringFormat]::new()
    try {
        $format.Trimming='EllipsisCharacter';$format.FormatFlags='NoWrap'
        $Graphics.DrawString($Text,$Font,$Brush,[Drawing.RectangleF]::new($X,$Y,$Width,54),$format)
    } finally { $format.Dispose() }
}
function Draw-StudyPaths($Graphics,$Pen,$Ink,$Font,$Paths,[bool]$Closed,$Labels,[int]$Top=105,[int]$Bottom=500,[bool]$Axes=$false) {
    if ($Paths.Count -lt 1 -or $Paths.Count -gt 16) { throw 'Use 1–16 paths.' }
    $lines=@(foreach($path in $Paths) {
        if ($path.Count -lt (2+[int]$Closed) -or $path.Count -gt 64) { throw 'Invalid number of points.' }
        $points=foreach($point in $path){[pscustomobject]@{X=(Get-StudyNumber $point[0]);Y=(Get-StudyNumber $point[1])}}
        ,@($points)
    })
    $mx=$lines | ForEach-Object {$_} | Measure-Object -Property X -Minimum -Maximum
    $my=$lines | ForEach-Object {$_} | Measure-Object -Property Y -Minimum -Maximum
    $dx=$mx.Maximum-$mx.Minimum;$dy=$my.Maximum-$my.Minimum
    if ($dx -eq 0 -and $dy -eq 0){throw 'Points must not all coincide.'}
    $scale=[math]::Min($(if($dx){720/$dx}else{[double]::MaxValue}),$(if($dy){($Bottom-$Top)/$dy}else{[double]::MaxValue}))
    if($Axes){
        $left=450-$dx*$scale/2
        $floor=$Bottom-($Bottom-$Top-$dy*$scale)/2
        $zeroX=$left-$mx.Minimum*$scale
        $zeroY=$floor+$my.Minimum*$scale
        $axis=[Drawing.Pen]::new([Drawing.Color]::FromArgb(136,148,165),1.5)
        try{
            if($zeroY -ge $Top -and $zeroY -le $Bottom){
                $Graphics.DrawLine($axis,72,[float]$zeroY,828,[float]$zeroY)
                Write-StudyText $Graphics $Ink $Font 'x' 835 ($zeroY-16) 30
            }
            if($zeroX -ge 72 -and $zeroX -le 828){
                $Graphics.DrawLine($axis,[float]$zeroX,$Top,[float]$zeroX,$Bottom)
                Write-StudyText $Graphics $Ink $Font 'y' ($zeroX+7) ($Top-23) 30
            }
        }finally{$axis.Dispose()}
    }
    foreach($line in $lines){
        $projected=@(foreach($point in $line){
            [Drawing.PointF]::new((450-$dx*$scale/2+($point.X-$mx.Minimum)*$scale),
                ($Bottom-($Bottom-$Top-$dy*$scale)/2-($point.Y-$my.Minimum)*$scale))
        })
        if($Closed){
            $Graphics.DrawPolygon($Pen,[Drawing.PointF[]]$projected)
            for($i=0;$i -lt $projected.Count;$i++){
                $label=if($Labels -and $i -lt $Labels.Count){[string]$Labels[$i]}else{[string][char](65+$i)}
                Write-StudyText $Graphics $Ink $Font $label ($projected[$i].X+10) ($projected[$i].Y-30) 100
            }
        }else{$Graphics.DrawLines($Pen,[Drawing.PointF[]]$projected)}
    }
}
function New-StudyDocument($Data,[string]$Directory,[string]$ImagePath) {
    $title=[string]$Data.title
    if (!$title){$title='Dimobox'}
    if($Data.kind -in @('document','slides')){
        $sections=@($Data.sections)
        if($sections.Count -notin (1..16) -or @($sections|Where-Object {![string]::IsNullOrWhiteSpace($_.text)}).Count -ne $sections.Count){throw 'Every section must contain text.'}
        [void][IO.Directory]::CreateDirectory($Directory)
        $base=Join-Path $Directory ('study-'+[guid]::NewGuid().ToString('N'))
        if($Data.kind -eq 'slides'){
            $html='<!doctype html><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>'+[Net.WebUtility]::HtmlEncode($title)+'</title><style>body{margin:0;background:#142236;color:white;font:clamp(18px,3vw,34px) system-ui}section{min-height:100vh;box-sizing:border-box;padding:8vw;scroll-snap-align:start;white-space:pre-wrap}html{scroll-snap-type:y mandatory}h1{color:#ffb567}img{display:block;max-height:42vh;max-width:100%;margin-top:24px}@media print{section{break-after:page;color:#15273d;background:white}}</style>'
            foreach($section in $sections){
                $html+='<section><h1>'+[Net.WebUtility]::HtmlEncode([string]$section.heading)+'</h1>'+[Net.WebUtility]::HtmlEncode([string]$section.text)
                if($ImagePath -and (Test-Path -LiteralPath $ImagePath -PathType Leaf)){
                    $thumb=Get-ChatThumbnail $ImagePath 980 640
                    if($thumb){
                        $stream=[IO.MemoryStream]::new()
                        try{$thumb.Save($stream,[Drawing.Imaging.ImageFormat]::Png);$html+='<img alt="" src="data:image/png;base64,'+[Convert]::ToBase64String($stream.ToArray())+'">'}finally{$stream.Dispose()}
                    }
                    $ImagePath=$null
                }
                $html+='</section>'
            }
            $file="$base.html";[IO.File]::WriteAllText($file,$html,[Text.UTF8Encoding]::new($false))
        }else{
            $file="$base.md"
            $body=foreach($section in $sections){"## $($section.heading)`n`n$($section.text)"}
            [IO.File]::WriteAllText($file,("# $title`n`n"+($body -join "`n`n")),[Text.UTF8Encoding]::new($false))
        }
        return "$title`n`n$file"
    }
    $bmp=[Drawing.Bitmap]::new(900,590)
    $g=[Drawing.Graphics]::FromImage($bmp)
    $ink=[Drawing.SolidBrush]::new([Drawing.Color]::FromArgb(20,40,65))
    $shade=[Drawing.SolidBrush]::new([Drawing.Color]::FromArgb(228,239,252))
    $accent=[Drawing.SolidBrush]::new([Drawing.Color]::FromArgb(30,112,175))
    $pen=[Drawing.Pen]::new($accent,3)
    $normal=[Drawing.Font]::new('Segoe UI',14);$large=[Drawing.Font]::new('Segoe UI',24)
    $lines=@();$result=$title;$csv=$null
    try{
        $g.Clear([Drawing.Color]::White);$g.SmoothingMode='AntiAlias'
        Write-StudyText $g $ink $large $title 42 23
        switch ([string]$Data.kind){
            'table' {
                $rows=$Data.rows;$columns=$rows[0].Count
                if($rows.Count -lt 1 -or $rows.Count -gt 13 -or $columns -lt 1 -or $columns -gt 7){throw 'Use 1–13 rows and 1–7 columns.'}
                $width=[int](816/$columns)
                $csv=@(for($row=0;$row -lt $rows.Count;$row++){
                    if($rows[$row].Count -ne $columns){throw 'Table rows must have the same number of columns.'}
                    $encoded=for($col=0;$col -lt $columns;$col++){
                        $cell=([string]$rows[$row][$col]) -replace '[\r\n]',' '
                        $x=42+$col*$width;$y=85+$row*36
                        $g.FillRectangle($shade,$x,$y,$width-1,35)
                        Write-StudyText $g $ink $normal $cell ($x+6) ($y+5) ($width-12)
                        if($cell -match '^\s*[=+@-]' -and $cell -notmatch '^[+-]?\d+(\.\d+)?$'){$cell="'$cell"}
                        '"'+$cell.Replace('"','""')+'"'
                    }
                    $encoded -join ','
                })
            }
            'chart' {
                $values=@($Data.values | ForEach-Object {Get-StudyNumber $_});$labels=@($Data.labels)
                if($values.Count -lt 1 -or $values.Count -gt 10 -or $labels.Count -ne $values.Count){throw 'Provide 1–10 matching labels and values.'}
                $range=$values | Measure-Object -Minimum -Maximum
                $min=[math]::Min(0,$range.Minimum);$max=[math]::Max(0,$range.Maximum)
                $scale=345/[math]::Max(1e-9,$max-$min);$zero=475+$min*$scale;$width=780/$values.Count
                if($Data.style -eq 'pie'){
                    $total=($values|Measure-Object -Sum).Sum
                    if($min -lt 0 -or $total -le 0){throw 'Pie charts require positive total and non-negative values.'}
                    $colors=@('SteelBlue','DarkOrange','SeaGreen','MediumPurple','Goldenrod','IndianRed','Teal','SlateBlue','Sienna','OliveDrab')
                    $angle=-90.0
                    for($i=0;$i -lt $values.Count;$i++){
                        $sweep=360*$values[$i]/$total;$brush=[Drawing.SolidBrush]::new([Drawing.Color]::FromName($colors[$i]))
                        try{
                            if($sweep -gt 0){$g.FillPie($brush,78,125,385,385,[float]$angle,[float]$sweep)}
                            $g.FillRectangle($brush,540,(125+$i*33),16,16)
                        }finally{$brush.Dispose()}
                        Write-StudyText $g $ink $normal "$($labels[$i]) · $($values[$i])" 570 (122+$i*33) 275
                        $angle+=$sweep
                    }
                }else{$g.DrawLine($pen,55,[float]$zero,845,[float]$zero)}
                for($i=0;$i -lt $values.Count;$i++){
                    $x=60+$i*$width;$bar=$zero-$values[$i]*$scale
                    if($Data.style -eq 'line'){
                        if($i -gt 0){$g.DrawLine($pen,[float]($x-$width/2),[float]($zero-$values[$i-1]*$scale),[float]($x+$width/2),[float]$bar)}
                        $g.FillEllipse($accent,[float]($x+$width/2-4),[float]($bar-4),8,8)
                    }elseif($Data.style -ne 'pie'){$g.FillRectangle($accent,[float]($x+8),[float][math]::Min($zero,$bar),[float]($width-16),[float]([math]::Abs($bar-$zero)+1))}
                    if($Data.style -eq 'pie'){continue}
                    Write-StudyText $g $ink $normal $labels[$i] $x 512 $width
                    Write-StudyText $g $ink $normal ([string]$Data.values[$i]) ($x+6) ([math]::Max(75,$bar-26)) $width
                }
            }
            'geometry' {
                if($Data.points){$points=$Data.points}else{$points=$Data.geometry}
                Draw-StudyPaths $g $pen $ink $normal (,@($points)) $true $Data.labels
            }
            'drawing' {
                Draw-StudyPaths $g $pen $ink $normal $Data.paths $false $null -Axes ([bool]$Data.axes)
                if($Data.caption){$result=[string]$Data.caption}
            }
            'sentence' {
                $words=@($Data.words);$links=@($Data.links)
                if($words.Count -notin (2..12) -or $links.Count -gt 11){throw 'Use 2–12 words and at most 11 links.'}
                $width=810/$words.Count
                for($i=0;$i -lt $words.Count;$i++){
                    $x=45+$i*$width
                    Write-StudyText $g $ink $normal $words[$i] $x 498 $width
                    $mark=if($Data.marks -and $i -lt $Data.marks.Count){$Data.marks[$i]}else{'none'}
                    $length=[math]::Min($width-4,9*$words[$i].Length)
                    if($mark -in @('subject','predicate')){
                        $g.DrawLine($pen,[float]$x,525,[float]($x+$length),525)
                        if($mark -eq 'predicate'){$g.DrawLine($pen,[float]$x,530,[float]($x+$length),530)}
                    }elseif($mark -ne 'none'){
                        for($offset=0;$offset -lt $length;$offset+=10){
                            $right=[math]::Min($length,$offset+6)
                            if($mark -eq 'modifier'){
                                $middle=$x+($offset+$right)/2
                                $g.DrawLine($pen,[float]($x+$offset),525,[float]$middle,522)
                                $g.DrawLine($pen,[float]$middle,522,[float]($x+$right),525)
                            }else{
                                $g.DrawLine($pen,[float]($x+$offset),525,[float]($x+$right),525)
                                if($mark -eq 'adverb' -and $offset+8 -lt $length){$g.FillEllipse($ink,[float]($x+$offset+8),524,2,2)}
                            }
                        }
                    }
                }
                for($i=0;$i -lt $links.Count;$i++){
                    $link=$links[$i];$from=[int]$link.from;$to=[int]$link.to
                    if($from -lt 0 -or $to -lt 0 -or $from -ge $words.Count -or $to -ge $words.Count -or $from -eq $to){throw 'Invalid word index.'}
                    $left=45+($from+0.5)*$width;$right=45+($to+0.5)*$width;$y=460-31*$i
                    $g.DrawLine($pen,[float]$left,492,[float]$left,[float]$y)
                    $g.DrawLine($pen,[float]$left,[float]$y,[float]$right,[float]$y)
                    $g.DrawLine($pen,[float]$right,[float]$y,[float]$right,492)
                    $g.DrawLine($pen,[float]($right-5),483,[float]$right,492)
                    $g.DrawLine($pen,[float]($right+5),483,[float]$right,492)
                    Write-StudyText $g $ink $normal ([string]$link.label) ([math]::Min($left,$right)+6) ($y-28) 220
                }
                $result=$words -join ' '
            }
            'euler' {
                $sets=@($Data.sets)
                if($sets.Count -notin @(2,3)){throw 'Provide two or three sets.'}
                $colors=@('SteelBlue','DarkOrange','SeaGreen')
                for($i=0;$i -lt $sets.Count;$i++){
                    $x=@(210,400,305)[$i];$y=if($i -eq 2){225}else{130}
                    $brush=[Drawing.SolidBrush]::new([Drawing.Color]::FromArgb(96,[Drawing.Color]::FromName($colors[$i])))
                    try{$g.FillEllipse($brush,$x,$y,280,280);$g.DrawEllipse($pen,$x,$y,280,280)}finally{$brush.Dispose()}
                    Write-StudyText $g $ink $large $sets[$i] ($x+35+65*$i) ($y+95) 160
                }
            }
            'fraction' {
                $a=ConvertTo-StudyFraction $Data.a;$b=ConvertTo-StudyFraction $Data.b
                $answer=Invoke-StudyFraction $a $b $Data.op
                $result="$(Format-StudyFraction $a) $($Data.op) $(Format-StudyFraction $b) = $(Format-StudyFraction $answer)"
                $x=90
                foreach($part in @($a,$b,$answer)){
                    if($part.D -eq 1){Write-StudyText $g $ink $large ([string]$part.N) $x 248 145}
                    else{
                        Write-StudyText $g $ink $large ([string]$part.N) $x 211 145
                        $g.DrawLine($pen,$x,260,($x+145),260)
                        Write-StudyText $g $ink $large ([string]$part.D) $x 272 145
                    }
                    $x+=255
                }
                Write-StudyText $g $ink $large $Data.op 275 243 65
                Write-StudyText $g $ink $large '=' 530 243 65
            }
            'equation' {
                $a=ConvertTo-StudyFraction $Data.a;$b=ConvertTo-StudyFraction $Data.b;$c=ConvertTo-StudyFraction $Data.c
                $delta=Invoke-StudyFraction $c $b '-'
                $result=if(!$a.N.IsZero){"x = $(Format-StudyFraction (Invoke-StudyFraction $delta $a '/'))"}elseif($delta.N.IsZero){L 'Бесконечно много решений' 'Infinitely many solutions'}else{L 'Нет решений' 'No solution'}
                $lines=@("($(Format-StudyFraction $a))x + ($(Format-StudyFraction $b)) = $(Format-StudyFraction $c)",
                    "($(Format-StudyFraction $a))x = $(Format-StudyFraction $delta)",$result)
            }
            'vector' {
                $a=@($Data.a|ForEach-Object {ConvertTo-StudyFraction $_});$b=@($Data.b|ForEach-Object {ConvertTo-StudyFraction $_})
                if($a.Count -notin @(2,3) -or $a.Count -ne $b.Count){throw 'Provide matching 2D or 3D vectors.'}
                if($Data.op -eq 'dot'){
                    $sum=New-StudyFraction 0 1
                    for($i=0;$i -lt $a.Count;$i++){$sum=Invoke-StudyFraction $sum (Invoke-StudyFraction $a[$i] $b[$i] '*') '+'}
                    $result="a · b = $(Format-StudyFraction $sum)"
                }else{
                    if($Data.op -notin @('+','-')){throw 'Unknown vector operation.'}
                    $parts=for($i=0;$i -lt $a.Count;$i++){Format-StudyFraction (Invoke-StudyFraction $a[$i] $b[$i] $Data.op)}
                    $result="a $($Data.op) b = ($($parts -join ', '))"
                }
                $lines=@("a = ($(@($a|ForEach-Object {Format-StudyFraction $_}) -join ', '))","b = ($(@($b|ForEach-Object {Format-StudyFraction $_}) -join ', '))",$result)
            }
            default {throw 'Unknown study document type.'}
        }
        for($i=0;$i -lt $lines.Count;$i++){Write-StudyText $g $ink $large $lines[$i] 48 (130+$i*75)}
        [void][IO.Directory]::CreateDirectory($Directory)
        $base=Join-Path $Directory ('study-'+[guid]::NewGuid().ToString('N'))
        $bmp.Save("$base.png",[Drawing.Imaging.ImageFormat]::Png)
        if($csv){[IO.File]::WriteAllLines("$base.csv",[string[]]$csv,[Text.UTF8Encoding]::new($true));return "$result`n`n$base.png`n`n$base.csv"}
        return "$result`n`n$base.png"
    }finally{
        foreach($resource in @($pen,$accent,$shade,$ink,$normal,$large,$g,$bmp)){$resource.Dispose()}
    }
}
