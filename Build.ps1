param(
    [Parameter(Mandatory=$true)][string]$Game,
    [Parameter(Mandatory=$true)][string]$Viewpoint,
    [Parameter(Mandatory=$true)][string]$Ecj,
    [string]$Pack,
    [string]$LegacyPack,
    [string]$MaterialFixture,
    [string]$EffectFixture,
    [string[]]$StatusFixtures,
    [string[]]$ProviderFixtures,
    [string[]]$RigPacks,
    [string[]]$AttachmentPacks,
    [string]$MotionDir,
    [switch]$Smoke,
    [switch]$IdleTests,
    [switch]$SophinaTests,
    [string]$Work=(Join-Path $PSScriptRoot 'work')
)
$ErrorActionPreference='Stop'
$Game=(Resolve-Path -LiteralPath $Game).Path
$Viewpoint=(Resolve-Path -LiteralPath $Viewpoint).Path
$Work=$ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($Work)
$java=Join-Path $Game 'jre64\bin\java.exe'
$files=@((Join-Path $Game 'projectzomboid.jar'),(Join-Path $Game 'ZombieBuddy.jar'),$Viewpoint)
foreach ($file in $files + @($java,$Ecj)) {
    if (!(Test-Path -LiteralPath $file -PathType Leaf)){throw "Missing $file"}
}
$classes=Join-Path $Work ('build-'+[guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $classes -Force | Out-Null
$cp=$files -join ';'
& $java -jar $Ecj -17 -proc:none -warn:none -encoding UTF-8 -cp $cp -d $classes "$PSScriptRoot\Source"
if($LASTEXITCODE -ne 0){throw "Compilation failed"}
$path=Join-Path $PSScriptRoot 'mods\PZAvatar'
$out=Join-Path $path '42\media\java\client'
New-Item -ItemType Directory -Force -Path $out,"$path\common" | Out-Null
$name=(Get-Content -LiteralPath "$path\42\mod.info" | Where-Object { $_ -match '^javaJarFile=' }) -replace '^javaJarFile=media/java/client/',''
if($name -notmatch '^PZAvatar-(\d+\.\d+\.\d+)\.jar$'){throw 'Invalid javaJarFile in PZAvatar'}
$version=$Matches[1]
& jar.exe --create --file "$out\$name" -C $classes bridge -C $classes pzaview
if($LASTEXITCODE -ne 0){throw "Packaging failed"}
if($Smoke -or $Pack){
    $tests=Join-Path $classes 'test-classes'
    $runtime="$out\$name;$tests;$($files[0]);$($files[1])"
    $cp="$runtime;$Viewpoint"
    & $java -jar $Ecj -17 -proc:none -warn:none -encoding UTF-8 -cp "$out\$name;$($files -join ';')" -d $tests "$PSScriptRoot\Tests"
    if($LASTEXITCODE -ne 0){throw "Test compilation failed"}
    & $java -cp $cp PathsCheck "$PSScriptRoot\mods" $version
    if($LASTEXITCODE -ne 0){throw "Mod descriptor check failed"}
    & $java --enable-native-access=ALL-UNNAMED -cp $cp HookCheck
    if($LASTEXITCODE -ne 0){throw "Hook check failed"}
    & $java --enable-native-access=ALL-UNNAMED -cp $cp bridge.InsideColliderTest @RigPacks
    if($LASTEXITCODE -ne 0){throw "Inside collider check failed"}
    & jar.exe --create --file "$classes\session.jar" --manifest "$PSScriptRoot\Tests\SessionCheck.mf" -C $tests bridge/SessionCheck.class
    if($LASTEXITCODE -ne 0){throw "Session test harness failed"}
    foreach($mode in 'without','with'){
        $testCP=if($mode -eq 'with'){$cp}else{$runtime}
        & $java --enable-native-access=ALL-UNNAMED "-Duser.home=$classes\empty-$mode" "-javaagent:$classes\session.jar" -cp $testCP bridge.SessionCheck $mode
        if($LASTEXITCODE -ne 0){throw "Session test failed ($mode Viewpoint)"}
    }
}
if($Pack){
    $peerFiles=@()
    & $java --enable-native-access=ALL-UNNAMED -cp $cp bridge.Preview $Pack $classes
    if($LASTEXITCODE -ne 0){throw "Preview failed"}
    & $java --enable-native-access=ALL-UNNAMED -cp $cp bridge.DisplayTest "$classes\test-home"
    if($LASTEXITCODE -ne 0){throw "Viewpoint test failed"}
    & $java --enable-native-access=ALL-UNNAMED -cp $cp bridge.HighlightTest $Pack
    if($LASTEXITCODE -ne 0){throw "Material test failed"}
    & $java --enable-native-access=ALL-UNNAMED -cp $cp bridge.LightingTest $Pack $classes
    if($LASTEXITCODE -ne 0){throw "Lighting test failed"}
    & $java --enable-native-access=ALL-UNNAMED -cp $cp pzaview.ShadowTest "$classes\test-home"
    if($LASTEXITCODE -ne 0){throw "Shadow test failed"}
    & $java --enable-native-access=ALL-UNNAMED -cp $cp bridge.RateTest $Pack
    if($LASTEXITCODE -ne 0){throw "Rate test failed"}
    & $java --enable-native-access=ALL-UNNAMED -cp $cp bridge.HipTest $Pack
    if($LASTEXITCODE -ne 0){throw "Hip retargeting failed"}
    $lua=Join-Path $PSScriptRoot 'mods\PZAvatar\42\media\lua'
    $test=Join-Path $PSScriptRoot 'Tests'
    if($SophinaTests -or $StatusFixtures){
        & $java --enable-native-access=ALL-UNNAMED -cp $cp bridge.StatusTest $Pack @StatusFixtures
        if($LASTEXITCODE -ne 0){throw "Local Animator input test failed"}
    }
    if($MaterialFixture){
        & $java --enable-native-access=ALL-UNNAMED -cp $cp bridge.MaterialTest $MaterialFixture
        if($LASTEXITCODE -ne 0){throw "Material animation failed"}
    }
    if($EffectFixture){
        & $java --enable-native-access=ALL-UNNAMED -cp $cp bridge.EffectsTest $EffectFixture "$classes\effects"
        if($LASTEXITCODE -ne 0){throw "Effect and peer safety tests failed"}
    }
    if($RigPacks){
        if($MotionDir){
            $source=Join-Path $MotionDir ([IO.Path]::GetFileNameWithoutExtension($Pack)+'.pzam')
            if((Test-Path -LiteralPath $source) -and (Split-Path -Parent $Pack) -eq (Resolve-Path -LiteralPath $MotionDir).Path){
                $fixture=Join-Path $classes 'Workshop'
                & "$PSScriptRoot\Workshop\New-AvatarMod.ps1" -ModId CompressionCheck -Pack $Pack -Destination $fixture -Compress
                $folder=Join-Path $fixture 'CompressionCheck\Contents\mods\CompressionCheck\common\media\PZAvatarBridge\avatars'
                $compressed=Join-Path $folder ([IO.Path]::GetFileName($Pack))
                & $java --enable-native-access=ALL-UNNAMED -cp $cp bridge.CompressionTest $classes $Pack $source $compressed ([IO.Path]::ChangeExtension($compressed,'.pzam'))
                if($LASTEXITCODE -ne 0){throw "Compressed avatar tests failed"}
                if($ProviderFixtures -and $ProviderFixtures[0] -eq $Pack -and $ProviderFixtures[1] -eq $source){
                    $peerFiles=@($compressed,[IO.Path]::ChangeExtension($compressed,'.pzam'))
                }
            }
            & $java --enable-native-access=ALL-UNNAMED -cp $cp bridge.MotionTest $MotionDir @RigPacks
            if($LASTEXITCODE -ne 0){throw "Body motion tests failed"}
        }
        & $java --enable-native-access=ALL-UNNAMED -cp $cp bridge.RigMatrixTest @RigPacks
        if($LASTEXITCODE -ne 0){throw "Cross-avatar rig check failed"}
        if($IdleTests){
            Push-Location -LiteralPath $Game
            try{
                & $java --enable-native-access=ALL-UNNAMED "-Djava.library.path=$Game;$Game\win64;$Game\jre64\bin" -cp $cp bridge.IdleMotionTest $Game @RigPacks
                if($LASTEXITCODE -ne 0){throw "Native idle motion test failed"}
                if($MotionDir){
                    & $java --enable-native-access=ALL-UNNAMED "-Djava.library.path=$Game;$Game\win64;$Game\jre64\bin" -cp $cp bridge.NativeStrideTest $Game $MotionDir @RigPacks
                    if($LASTEXITCODE -ne 0){throw "Native stride test failed"}
                }
                & $java --enable-native-access=ALL-UNNAMED "-Djava.library.path=$Game;$Game\win64;$Game\jre64\bin" -cp $cp bridge.GripTest $Game @RigPacks
                if($LASTEXITCODE -ne 0){throw "Native grip test failed"}
                & $java --enable-native-access=ALL-UNNAMED "-Djava.library.path=$Game;$Game\win64;$Game\jre64\bin" -cp $cp bridge.OrbitTest "$classes\test-home" $Game
                if($LASTEXITCODE -ne 0){throw "Viewpoint mount test failed"}
                & $java --enable-native-access=ALL-UNNAMED "-Djava.library.path=$Game;$Game\win64;$Game\jre64\bin" -cp $cp bridge.MealOrbitTest $Game @RigPacks
                if($LASTEXITCODE -ne 0){throw "Viewpoint meal contact test failed"}
                & $java --enable-native-access=ALL-UNNAMED "-Djava.library.path=$Game;$Game\win64;$Game\jre64\bin" -cp $cp bridge.SeatMotionTest $Game @RigPacks
                if($LASTEXITCODE -ne 0){throw "Furniture contact test failed"}
            }finally{Pop-Location}
        }
    }
    if($AttachmentPacks){
        & $java --enable-native-access=ALL-UNNAMED -cp $cp bridge.AttachmentTest @AttachmentPacks
        if($LASTEXITCODE -ne 0){throw "Hand attachment check failed"}
    }
    if($SophinaTests){
        & $java --enable-native-access=ALL-UNNAMED -cp $cp bridge.BloodTest $classes $Pack
        if($LASTEXITCODE -ne 0){throw "PZ blood rendering check failed"}
        & $java --enable-native-access=ALL-UNNAMED -cp $cp bridge.TransparencyTest $Pack
        if($LASTEXITCODE -ne 0){throw "Transparency and sorting check failed"}
        & $java --enable-native-access=ALL-UNNAMED -cp $cp pzaview.InventoryFixture "$classes\test-home" $classes
        if($LASTEXITCODE -ne 0){throw "Viewpoint inventory check failed"}
        & $java --enable-native-access=ALL-UNNAMED -cp $cp bridge.MultiplayerTest "$classes\test-home"
        if($LASTEXITCODE -ne 0){throw "Multiplayer check failed"}
        if($LegacyPack){
            & $java --enable-native-access=ALL-UNNAMED -cp $cp bridge.LibraryTest $Pack $LegacyPack $classes
            if($LASTEXITCODE -ne 0){throw "Library check failed"}
        }
    }
    Push-Location -LiteralPath $Game
    try{
        & $java --enable-native-access=ALL-UNNAMED -cp $cp bridge.WorkshopTest "$PSScriptRoot\Workshop\AvatarPack" 0
        if($LASTEXITCODE -ne 0){throw "Workshop template check failed"}
        if($ProviderFixtures){
            if($ProviderFixtures.Count -ne 4){throw "Expected two pairs of PZA and PZAM files"}
            & $java --enable-native-access=ALL-UNNAMED -cp $cp bridge.AvatarSwitchTest $classes $ProviderFixtures[0] $ProviderFixtures[2] $ProviderFixtures[1] $ProviderFixtures[3]
            if($LASTEXITCODE -ne 0){throw "Viewpoint avatar switching failed"}
            & $java --enable-native-access=ALL-UNNAMED -cp $cp bridge.ProviderTest $classes @ProviderFixtures
            if($LASTEXITCODE -ne 0){throw "Avatar provider tests failed"}
            & $java --enable-native-access=ALL-UNNAMED -cp $cp bridge.ProviderWireTest $classes @ProviderFixtures $lua @peerFiles
            if($LASTEXITCODE -ne 0){throw "Provider network tests failed"}
        }
        & $java -cp $cp bridge.LuaTest "$test\ServerFixture.lua" "$lua\shared\PZAProtocol.lua" "$lua\server\PZARelay.lua" "$test\ProtocolTest.lua"
        if($LASTEXITCODE -ne 0){throw "Relay check failed"}
        & $java -cp $cp bridge.LuaTest "$lua\client\PZARich.lua" "$test\RichTest.lua"
        if($LASTEXITCODE -ne 0){throw "Rich text check failed"}
        if($SophinaTests){
            & $java --enable-native-access=ALL-UNNAMED -cp $cp bridge.WheelTest (Split-Path -Parent $lua) "$classes\wheel" $test "$classes\test-home\Zomboid\AvatarBridge"
            if($LASTEXITCODE -ne 0){throw "Wheel and client check failed"}
            & $java --enable-native-access=ALL-UNNAMED -cp $cp bridge.WireTest $lua "$classes\test-home\Zomboid\AvatarBridge"
            if($LASTEXITCODE -ne 0){throw "Network serialization failed"}
        }
    }finally{Pop-Location}
    Write-Output "Preview: $classes"
}
