param(
    [Parameter(Mandatory=$true)][ValidatePattern('^[A-Za-z][A-Za-z0-9_-]{1,79}$')][string]$ModId,
    [Parameter(Mandatory=$true)][string[]]$Pack,
    [string]$Title=$ModId,
    [switch]$Compress,
    [string]$Destination=(Join-Path $PSScriptRoot 'Staging')
)
$ErrorActionPreference='Stop'
if([string]::IsNullOrWhiteSpace($Title) -or $Title -match '[\x00-\x1f]'){throw 'Invalid title'}
if($Pack.Count -eq 0){throw 'No avatar packs selected'}
$dir=Join-Path $Destination $ModId
if(Test-Path -LiteralPath $dir){throw "Output directory already exists: $dir"}
$items=[ordered]@{}
if(!('ZedAvatar.AvatarCompression' -as [type])){
    Add-Type -Path (Join-Path $PSScriptRoot '..\Unity\Editor\AvatarCompression.cs')
}
$keys=@{}
foreach($file in $Pack){
    $source=Get-Item -LiteralPath $file
    if($source.PSIsContainer -or $source.Extension -ine '.pza' -or $source.Length -lt 32 -or $source.Length -gt 384MB){
        throw "Expected an exported .pza file: $file"
    }
    $name=$source.BaseName
    if($items.Contains("$name.pza")){throw "Duplicate file name: $name"}
    $keys[$name]=[ZedAvatar.AvatarCompression]::Verify($source.FullName,$false,$null)
    $items["$name.pza"]=$source.FullName
    $motion=[IO.Path]::ChangeExtension($source.FullName,'.pzam')
    if(!(Test-Path -LiteralPath $motion -PathType Leaf)){
        Write-Warning "No companion motion file for $name. The game will use its default body animation."
        continue
    }
    $null=[ZedAvatar.AvatarCompression]::Verify($motion,$true,$keys[$name])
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
    if($Compress){
        $key=$keys[[IO.Path]::GetFileNameWithoutExtension($target)]
        $motion=[IO.Path]::GetExtension($target) -ieq '.pzam'
        $size=[ZedAvatar.AvatarCompression]::Compress($target,$motion,$key)
        Write-Output "$($item.Key) $size bytes"
    }
}
Write-Output "Prepared $($Pack.Count) avatars in $dir. No uploads were made."
