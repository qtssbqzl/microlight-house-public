param([switch]$Unsigned,[string]$Jdk=$env:JAVA_HOME,[string]$Sdk=$env:ANDROID_HOME)
$ErrorActionPreference='Stop'
if(!$Jdk -or !$Sdk){throw 'Set JAVA_HOME to a JDK 17 directory and ANDROID_HOME to an Android SDK 34 directory, or pass -Jdk and -Sdk.'}
$Jdk=(Resolve-Path -LiteralPath $Jdk).Path
$Sdk=(Resolve-Path -LiteralPath $Sdk).Path
$originalJava=$env:JAVA_HOME
$env:JAVA_HOME=$Jdk
$tools=Join-Path $Sdk 'build-tools/34.0.0'
$android=Join-Path $Sdk 'platforms/android-34/android.jar'
$keystore=Join-Path $PSScriptRoot 'dist/debug.keystore'
function Invoke-AndroidTool($exe,[string[]]$params){
 & $exe @params
 if($LASTEXITCODE){throw "Build failed $exe"}
}
Push-Location $PSScriptRoot
try{
 $out="dist/build-$([guid]::NewGuid())"
 New-Item -ItemType Directory "$out/classes" -Force|Out-Null
 $art=@('-Dfile.encoding=UTF-8','-Djava.awt.headless=true','art/ChatArt.java',"$out/res","$out/bubbles.png")
 $manifest='mobile/AndroidManifest.xml'
 Invoke-AndroidTool "$env:JAVA_HOME/bin/java.exe" $art
 New-Item -ItemType Directory "$out/res/drawable-nodpi"|Out-Null
 Copy-Item -LiteralPath art/house.png -Destination "$out/res/drawable-nodpi/house_art.png"
 New-Item -ItemType Directory "$out/res/mipmap-anydpi-v26"|Out-Null
 foreach($name in @('ic_launcher','ic_launcher_round')){
   Copy-Item -LiteralPath art/house.xml -Destination "$out/res/mipmap-anydpi-v26/$name.xml"
 }
 Invoke-AndroidTool "$tools/aapt2.exe" @('compile','--dir',"$out/res",'-o',"$out/art.zip")
 Invoke-AndroidTool "$env:JAVA_HOME/bin/javac.exe" @('-encoding','UTF-8','-source','8','-target','8','-classpath',$android,'-d',"$out/classes",'mobile/MediaLab.java','mobile/ChatLab.java','mobile/GoBoard.java','mobile/SketchPad.java','mobile/ChatLook.java','mobile/LookPage.java','mobile/ChatCapture.java','mobile/Inbox.java','mobile/InboxService.java','mobile/LinkStore.java','mobile/HomeChannel.java','mobile/ChatSource.java','mobile/DemoChat.java','mobile/Play.java','mobile/LocalHistory.java','mobile/RoomPack.java','mobile/RoomPage.java','mobile/RoomChat.java','mobile/RoomTimeline.java','mobile/RoomPanel.java','mobile/RoomControls.java','mobile/RoomGL.java','mobile/RoomPlan.java','mobile/RoomScene.java','mobile/RoomActor.java','mobile/RoomCast.java','mobile/RoomLink.java','mobile/RoomFeed.java','mobile/RoomDay.java','mobile/RoomSpaces.java','mobile/RoomRig.java','mobile/RoomGlb.java','mobile/RoomModels.java','mobile/RoomStyle.java','mobile/RoomMotion.java','mobile/RoomAmbience.java','mobile/HouseBackup.java')
 Invoke-AndroidTool "$env:JAVA_HOME/bin/jar.exe" @('cf',"$out/input.jar",'-C',"$out/classes",'.')
 Invoke-AndroidTool "$tools/d8.bat" @('--min-api','28','--lib',$android,'--output',$out,"$out/input.jar")
 $apk=if($Unsigned){'dist/MicroLight-unsigned.apk'}else{'dist/MicroLight-debug.apk'}
 # Keep unreviewed local files out of the application even if they exist in assets/.
 New-Item -ItemType Directory "$out/assets" | Out-Null
 foreach($part in @('peer.mha','credits.txt')){
   Copy-Item -LiteralPath "assets/$part" -Destination "$out/assets/$part"
 }
 Copy-Item -LiteralPath 'LICENSE' -Destination "$out/assets/LICENSE.txt"
 $link=@('link','-I',$android,'--manifest',$manifest,"$out/art.zip",'-o',"$out/base.apk")
 $link+=@('-A',"$out/assets",'-0','mha')
 Invoke-AndroidTool "$tools/aapt2.exe" $link
 Push-Location $out
 try{Invoke-AndroidTool "$tools/aapt.exe" @('add','base.apk','classes.dex')}finally{Pop-Location}
 Invoke-AndroidTool "$tools/zipalign.exe" @('-f','4',"$out/base.apk","$out/ready.apk")
 if($Unsigned){
   Copy-Item -LiteralPath "$out/ready.apk" -Destination $apk -Force
 }else{
   if(!(Test-Path -LiteralPath $keystore)){
     Invoke-AndroidTool "$Jdk/bin/keytool.exe" @('-genkeypair','-alias','androiddebugkey','-keyalg','RSA','-keysize','2048','-validity','10000','-dname','CN=Android Debug,O=Android,C=US','-keystore',$keystore,'-storepass','android','-keypass','android')
   }
   Invoke-AndroidTool "$tools/apksigner.bat" @('sign','--ks',$keystore,'--ks-key-alias','androiddebugkey','--ks-pass','pass:android','--out',$apk,"$out/ready.apk")
   Invoke-AndroidTool "$tools/apksigner.bat" @('verify',$apk)
 }
 & "$tools/aapt.exe" dump badging $apk|Select-String '^package:|^sdkVersion|^targetSdk|^application-label:'
}finally{Pop-Location; $env:JAVA_HOME=$originalJava}
