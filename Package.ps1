#requires -Version 7.4
param(
    [Parameter(Mandatory=$true)][string]$Unity,
    [string]$Work=(Join-Path $PSScriptRoot 'work'),
    [string]$Destination=(Join-Path $PSScriptRoot 'outputs'),
    [switch]$CheckImport
)
$ErrorActionPreference='Stop'
$Unity=(Resolve-Path -LiteralPath $Unity).Path
$Work=$ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($Work)
$Destination=$ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($Destination)
$stage=Join-Path $Work ('package-'+[guid]::NewGuid().ToString('N'))
$runtime=Join-Path $PSScriptRoot 'mods\PZAvatar\42'
$version=(Get-Content -LiteralPath "$runtime\mod.info" | Where-Object {$_ -match '^modversion='}) -replace '^modversion=',''
if($version -notmatch '^\d+\.\d+\.\d+$'){throw 'Invalid mod version'}
$name="PZAvatar-$version"
$output=Join-Path $Destination $name
if(Test-Path -LiteralPath $output){throw "Release directory exists: $output"}
New-Item -ItemType Directory -Path $stage -Force | Out-Null

# Only the game mod is packaged here. Avatar providers have their own Workshop/ tool.
$zipPath="$stage\$name.zip"
$jar="media/java/client/$name.jar"
$required=@('mod.info','poster.png','icon.png',$jar,'media/lua/client/PZAClient.lua','media/lua/server/PZARelay.lua',
    'media/lua/shared/PZAProtocol.lua','media/ui/PZA/Lucide-LICENSE.txt')
foreach($item in $required){
    if(!(Test-Path -LiteralPath (Join-Path $runtime $item) -PathType Leaf)){throw "Missing $item. Run Build.ps1 first."}
}
$jarFile=[IO.Compression.ZipFile]::OpenRead((Join-Path $runtime $jar))
try{
    foreach($entry in $jarFile.Entries){
        if($entry.FullName -cnotmatch '^(?:META-INF/(?:MANIFEST\.MF)?|(?:bridge|pzaview)/(?:[\w$]+\.class)?)$'){
            throw "Unexpected JAR entry: $($entry.FullName)"
        }
    }
    foreach($main in 'bridge/Main.class','pzaview/Main.class'){
        if(!$jarFile.GetEntry($main)){throw "Missing $main"}
    }
}finally{$jarFile.Dispose()}
$zip=[IO.Compression.ZipFile]::Open($zipPath,'Create')
try{
    $null=$zip.CreateEntry('mods/PZAvatar/common/')
    foreach($file in Get-ChildItem -LiteralPath $runtime -File -Recurse -Force){
        $path=[IO.Path]::GetRelativePath($runtime,$file.FullName).Replace('\','/')
        if($path -cnotin $required -and $path -cnotmatch '^media/(lua/(client|server|shared)/\w+\.lua|lua/shared/Translate/(CN|EN)/UI\.json|ui/PZA/[\w-]+\.png)$'){
            throw "Unexpected mod file: $path"
        }
        $null=[IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip,$file.FullName,"mods/PZAvatar/42/$path")
    }
    $null=[IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip,"$PSScriptRoot\Art\preview.png","preview.png")
}finally{$zip.Dispose()}

function New-ExporterProject([string]$project){
    New-Item -ItemType Directory -Path "$project\Assets","$project\Packages","$project\ProjectSettings" | Out-Null
    $dependencies=@{}
    foreach($module in 'animation','assetbundle','audio','imageconversion','imgui','jsonserialize','particlesystem','physics','ui'){
        $dependencies["com.unity.modules.$module"]='1.0.0'
    }
    @{dependencies=$dependencies} | ConvertTo-Json | Set-Content -LiteralPath "$project\Packages\manifest.json" -Encoding utf8NoBOM
    'm_EditorVersion: 2022.3.22f1' | Set-Content -LiteralPath "$project\ProjectSettings\ProjectVersion.txt" -Encoding utf8NoBOM
}
function Invoke-ExporterUnity([string]$project,[string[]]$operation){
    $log="$project.log"
    $options=@('-batchmode','-nographics','-quit','-projectPath',$project,'-logFile',$log)+$operation
    $quoted=$options | ForEach-Object { '"'+$_+'"' }
    $process=Start-Process -FilePath $Unity -ArgumentList $quoted -Wait -WindowStyle Hidden -PassThru
    if($process.ExitCode -ne 0 -or !(Test-Path -LiteralPath $log) -or
        (Select-String -LiteralPath $log -Pattern 'error CS\d+|Scripts have compiler errors' -Quiet)){
        throw "Unity returned $($process.ExitCode). Check $log"
    }
}
$project=Join-Path $stage 'Export'
New-ExporterProject $project
$base='Assets/PZAvatarBridge'
$package="$stage\$name.unitypackage"
$assets=@('','/Editor')+@(Get-ChildItem -LiteralPath "$PSScriptRoot\Unity\Editor" -File |
    Where-Object Extension -in '.cs','.shader' | ForEach-Object { '/Editor/'+$_.Name })
$expected=@{}
foreach($asset in $assets){
    $source="$PSScriptRoot/Unity$asset"
    $target="$project/$base$asset"
    $guid=(Select-String -LiteralPath "$source.meta" -Pattern '^guid: ([\da-f]{32})$').Matches.Groups[1].Value
    if(!$guid -or $expected.ContainsKey($guid)){throw "Invalid Unity GUID: $asset"}
    $expected[$guid]="$base$asset"
    if($asset -eq '' -or $asset -eq '/Editor'){New-Item -ItemType Directory -Path $target | Out-Null}
    else{Copy-Item -LiteralPath $source -Destination $target}
    Copy-Item -LiteralPath "$source.meta" -Destination "$target.meta"
}
Invoke-ExporterUnity $project @('-exportPackage',$base,$package)
if(!(Test-Path -LiteralPath $package -PathType Leaf)){throw "No Unity package. Check $project.log"}

$unpacked=New-Item -ItemType Directory -Path "$stage\unpacked"
$stream=[IO.File]::OpenRead($package)
$gzip=[IO.Compression.GZipStream]::new($stream,[IO.Compression.CompressionMode]::Decompress)
try{[System.Formats.Tar.TarFile]::ExtractToDirectory($gzip,$unpacked.FullName,$false)}
finally{$gzip.Dispose();$stream.Dispose()}
if(@(Get-ChildItem -LiteralPath $unpacked.FullName -Force).Count -ne $expected.Count){throw 'Extra or missing Unity asset'}
foreach($id in $expected.Keys){
    $path=(Get-Content -Raw -LiteralPath "$unpacked\$id\pathname").Trim()
    if($path -cne $expected[$id]){throw "Unexpected asset path: $path"}
    $file="$unpacked\$id\asset"
    if($path -match '\.(cs|shader)$'){
        if((Get-FileHash -LiteralPath $file).Hash -ne (Get-FileHash -LiteralPath "$project/$path").Hash){throw "Unity export differs: $path"}
    }elseif(Test-Path -LiteralPath $file){throw "Directory has unexpected content: $path"}
}
if($CheckImport){
    $verify=Join-Path $stage 'Import'
    New-ExporterProject $verify
    Invoke-ExporterUnity $verify @('-importPackage',$package)
    foreach($asset in $assets){
        $path="$verify/$base$asset"
        if(!(Test-Path -LiteralPath "$path.meta")){throw "Unity import missing: $asset"}
        if($asset -match '\.(cs|shader)$' -and
            (Get-FileHash -LiteralPath $path).Hash -ne (Get-FileHash -LiteralPath "$PSScriptRoot/Unity$asset").Hash){
            throw "Unity import differs: $asset"
        }
    }
}
New-Item -ItemType Directory -Path $output | Out-Null
Copy-Item -LiteralPath $package,$zipPath -Destination $output
Get-ChildItem -LiteralPath $output -File | Get-FileHash
