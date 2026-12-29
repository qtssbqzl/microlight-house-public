param([string]$Jdk=$env:JAVA_HOME,[string]$Node='node',[switch]$WithDsh,[string]$JsonJar=$env:JSON_JAR)
$ErrorActionPreference='Stop'
if(!$Jdk){throw 'Set JAVA_HOME or use -Jdk'}
if($WithDsh -and (!$env:WN_CLI -or !(Test-Path -LiteralPath $env:WN_CLI))){throw 'Missing WN_CLI'}
$jar=if($JsonJar){Get-Item -LiteralPath $JsonJar}else{Get-ChildItem "$env:USERPROFILE/.gradle/caches/modules-2/files-2.1/org.json/json/20240303" -Recurse -Filter json-20240303.jar -ErrorAction SilentlyContinue | Select-Object -First 1}
if(!$jar){throw 'Missing local org.json:json:20240303'}
$out=Join-Path ([IO.Path]::GetTempPath()) ('wn-'+[guid]::NewGuid())
New-Item -ItemType Directory -Path $out|Out-Null
$prevJava=$env:WN_JAVA
$prevCp=$env:WN_JAVA_CP
Push-Location $PSScriptRoot
try{
 & "$Jdk/bin/javac.exe" -encoding UTF-8 -cp $jar.FullName -d $out mobile/Inbox.java test/InboxSmoke.java mobile/HomeChannel.java mobile/ChatSource.java mobile/DemoChat.java mobile/Play.java mobile/LocalHistory.java test/HistorySmoke.java test/DemoSmoke.java test/PhoneSmoke.java mobile/RoomPlan.java mobile/RoomPanel.java mobile/RoomScene.java mobile/RoomActor.java mobile/RoomDay.java mobile/RoomSpaces.java mobile/RoomRig.java mobile/RoomGlb.java mobile/RoomPack.java mobile/RoomStyle.java mobile/RoomMotion.java mobile/RoomFeed.java mobile/RoomTimeline.java test/RoomSmoke.java
 if($LASTEXITCODE){throw 'javac failed'}
 $android=if($env:ANDROID_HOME){Join-Path $env:ANDROID_HOME 'platforms/android-34/android.jar'}
 if($android -and (Test-Path -LiteralPath $android)){
   & "$Jdk/bin/javac.exe" -encoding UTF-8 -cp "$out;$($jar.FullName);$android" -d $out mobile/HouseBackup.java test/PhoneArchiveSmoke.java
   if($LASTEXITCODE){throw 'Phone archive compilation failed'}
   & "$Jdk/bin/java.exe" -cp "$out;$($jar.FullName);$android" home.channel.PhoneArchiveSmoke
   if($LASTEXITCODE){throw 'Phone archive test failed'}
 }else{Write-Warning 'Phone archive test requires Android SDK 34'}
 & "$Jdk/bin/java.exe" -cp "$out;$($jar.FullName)" home.channel.RoomSmoke
 if($LASTEXITCODE){throw 'Room test failed'}
 & "$Jdk/bin/java.exe" -cp "$out;$($jar.FullName)" home.channel.InboxSmoke
 if($LASTEXITCODE){throw 'Inbox test failed'}
 & "$Jdk/bin/java.exe" -cp "$out;$($jar.FullName)" home.channel.HistorySmoke "$out/archive"
 if($LASTEXITCODE){throw 'History test failed'}
 $env:WN_JAVA="$Jdk/bin/java.exe"
 $env:WN_JAVA_CP="$out;$($jar.FullName)"
 & $Node --test test/plugin.test.mjs test/transport.test.mjs test/migration.test.mjs test/history.test.mjs test/ownership.test.mjs test/ledger.test.mjs test/network.test.mjs test/managed.test.mjs test/care.test.mjs test/import-books.test.mjs
 if($LASTEXITCODE){throw 'Tests failed'}
 if($WithDsh){
   & ./test/install-smoke.ps1
   & $Node test/lab.mjs
   if($LASTEXITCODE){throw 'DSH test failed'}
   & $Node test/lab.mjs --check-live
   if($LASTEXITCODE){throw 'DSH multi-turn test failed'}
   & $Node test/lab.mjs --check-network
   if($LASTEXITCODE){throw 'DSH network test failed'}
   & $Node test/lab.mjs --check-wake
   if($LASTEXITCODE){throw 'DSH wake test failed'}
   & $Node test/lab.mjs --check-care
   if($LASTEXITCODE){throw 'DSH usage or inline wait failed'}
   & $Node test/lab.mjs --check-preset --scoped-mcp
   if($LASTEXITCODE){throw 'DSH private preset isolation failed'}
 }
}finally{
 Pop-Location
 $env:WN_JAVA=$prevJava
 $env:WN_JAVA_CP=$prevCp
}
