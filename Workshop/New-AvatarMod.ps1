param(
    [Parameter(Mandatory=$true)][ValidatePattern('^[A-Za-z][A-Za-z0-9_-]{1,79}$')][string]$ModId,
    [Parameter(Mandatory=$true)][string[]]$Pack,
    [string]$Title=$ModId,
    [string]$Destination=(Join-Path $PSScriptRoot 'Staging')
)
$ErrorActionPreference='Stop'
if([string]::IsNullOrWhiteSpace($Title) -or $Title -match '[\x00-\x1f]'){throw 'Invalid title'}
if($Pack.Count -eq 0){throw 'No avatar packs selected'}
$dir=Join-Path $Destination $ModId
if(Test-Path -LiteralPath $dir){throw "Output directory already exists: $dir"}
$items=[ordered]@{}
foreach($file in $Pack){
    $source=Get-Item -LiteralPath $file
    if($source.PSIsContainer -or $source.Extension -ine '.pza' -or $source.Length -lt 32 -or $source.Length -gt 384MB){
        throw "Expected an exported .pza file: $file"
    }
    $name=$source.BaseName
    if($items.Contains("$name.pza")){throw "Duplicate file name: $name"}
    $stream=[IO.BinaryReader]::new([IO.File]::OpenRead($source.FullName))
    try{
        if([Text.Encoding]::ASCII.GetString($stream.ReadBytes(4)) -cnotmatch '^PZA[1-7]$'){throw "Unknown PZA version: $file"}
    }finally{$stream.Dispose()}
    $items["$name.pza"]=$source.FullName
    $motion=[IO.Path]::ChangeExtension($source.FullName,'.pzam')
    if(!(Test-Path -LiteralPath $motion -PathType Leaf)){
        Write-Warning "No companion motion file for $name. The game will use its default body animation."
        continue
    }
    $stream=[IO.BinaryReader]::new([IO.File]::OpenRead($motion))
    try{
        if($stream.BaseStream.Length -lt 240 -or $stream.BaseStream.Length -gt 27MB -or
            $stream.ReadInt32() -ne 0x324D5A50 -or
            [BitConverter]::ToString($stream.ReadBytes(32)).Replace('-','') -ne (Get-FileHash -LiteralPath $source.FullName -Algorithm SHA256).Hash){
            throw "Motion file does not match $name.pza"
        }
    }finally{$stream.Dispose()}
    $items["$name.pzam"]=$motion
}
$mod=Join-Path $dir "Contents\mods\$ModId"
$avatars=Join-Path $mod 'common\media\PZAvatarBridge\avatars'
$version=Join-Path $mod '42'
$utf8=[Text.UTF8Encoding]::new($false)
$template=Join-Path $PSScriptRoot 'AvatarPack'
$meta=[IO.File]::ReadAllText((Join-Path $template 'workshop.txt')).Replace('Example Avatar Pack',$Title)
$info=[IO.File]::ReadAllText((Join-Path $template 'Contents\mods\ExampleAvatarPack\42\mod.info')).Replace('ExampleAvatarPack',$ModId).Replace('Example Avatar Pack',$Title)
New-Item -ItemType Directory -Path $dir -ErrorAction Stop | Out-Null
[void][IO.Directory]::CreateDirectory($avatars)
[void][IO.Directory]::CreateDirectory($version)
[IO.File]::WriteAllText((Join-Path $dir 'workshop.txt'),$meta,$utf8)
[IO.File]::WriteAllText((Join-Path $version 'mod.info'),$info,$utf8)
Copy-Item -LiteralPath (Join-Path $template 'preview.png') -Destination $dir
foreach($item in $items.GetEnumerator()){
    $target=Join-Path $avatars $item.Key
    [IO.File]::Copy($item.Value,$target,$false)
    if((Get-FileHash -LiteralPath $target).Hash -ne (Get-FileHash -LiteralPath $item.Value).Hash){throw "Copy verification failed for $target"}
}
Write-Output "Prepared $($Pack.Count) avatars in $dir. No uploads were made."
