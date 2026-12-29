#Requires -Version 7.0
param([switch]$CheckOnly)
$ErrorActionPreference='Stop'
$homeDir=Join-Path $env:USERPROFILE '.dsh'
$desktop=Join-Path $homeDir 'profiles\desktop'
$manifest=Join-Path $desktop 'package.json'
$package='dsh-whalenest'
$source=Join-Path $PSScriptRoot 'plugin'
$link=Join-Path $desktop "node_modules\$package"
$storage=Join-Path $env:USERPROFILE '.whalenest\desktop'
$command=(Get-Command node.exe -CommandType Application -ErrorAction Stop).Source
if([int](& $command -p "process.versions.node.split('.')[0]") -lt 24){ throw 'Node.js 24 or later is required' }
if(!$env:JAVA_HOME -or !(Test-Path -LiteralPath (Join-Path $env:JAVA_HOME 'bin/keytool.exe'))){ throw 'Set JAVA_HOME to a JDK with keytool before starting DSH' }
foreach($file in @('binding.json','device-network.json','transport.json')){
 if(Test-Path -LiteralPath (Join-Path $storage $file)){throw 'Existing MicroLight data found. This installer is for a new profile only.'}
}
$raw=[IO.File]::ReadAllText($manifest)
$profile=ConvertFrom-Json -InputObject $raw
if($profile.dependencies.$package -or $package -in $profile.dsh.profile.bundles -or (Test-Path -LiteralPath $link)){throw 'Already installed or conflicting package'}
if(!$profile.dependencies -or $null -eq $profile.dsh.profile.bundles){throw 'Unsupported DSH profile. No changes made.'}
if(!(Test-Path -LiteralPath (Join-Path $desktop 'node_modules') -PathType Container)){throw 'Initialize DSH before installation'}
$root=Join-Path $homeDir "plugins\$package"
if(Test-Path $root){throw 'Plugin directory already exists'}
$sources=Get-ChildItem -LiteralPath $source -File | Where-Object { $_.Extension -in '.js','.mjs' -or $_.Name -in 'package.json','cordis.patch.yml','dsh.plugin.json' }
foreach($item in $sources){ if($item.LinkType){throw 'Unexpected link in plugin'} }
foreach($name in @('index.js','client.js','mcp.mjs','companion.js','cordis.patch.yml','package.json','dsh.plugin.json')){
 if($name -notin $sources.Name){throw "Missing plugin file: $name"}
}
if($CheckOnly){ Write-Output 'Ready for initial registration. No changes made.'; return }
New-Item -ItemType Directory -Path $storage -Force|Out-Null
$backup=Join-Path $storage ('profile-'+(Get-Date -Format yyyyMMddHHmmss)+'.bak')
Copy-Item -LiteralPath $manifest -Destination $backup
New-Item -ItemType Directory -Path $root | Out-Null
foreach($item in $sources){Copy-Item -LiteralPath $item.FullName -Destination $root}
# Limit the new MCP client to the companion preset. No tools until the user sets up a channel.
$patchFile=Join-Path $root 'cordis.patch.yml'
$patchText=[IO.File]::ReadAllText($patchFile)
if($patchText -notmatch 'dsh-mcp-client'){
 $mcp=@{id='whalenest-tools';name='@deepseek-ai/dsh-mcp-client';config=@{
    transport='stdio';serverName='whalenest';toolCallTimeoutMs=620000;command=$command
    args=@((Join-Path $root 'mcp.mjs'),(Join-Path $storage 'transport.json'),'--allow-setup')
 }}
 $declaration=ConvertTo-Json -InputObject $mcp -Depth 8 -Compress
 [IO.File]::WriteAllText($patchFile,$patchText.TrimEnd()+"`n          - "+$declaration+"`n",[Text.UTF8Encoding]::new($false))
}
New-Item -ItemType Junction -Path $link -Target $root|Out-Null
$profile.dependencies|Add-Member -NotePropertyName $package -NotePropertyValue ('link:'+$root.Replace('\','/'))
$profile.dsh.profile.bundles+=@($package)
if([IO.File]::ReadAllText($manifest) -cne $raw){throw 'Profile changed during installation'}
$tmp=Join-Path $desktop ('whalenest-'+[guid]::NewGuid()+'.tmp')
[IO.File]::WriteAllText($tmp,($profile|ConvertTo-Json -Depth 80))
[IO.File]::Replace($tmp,$manifest,($backup+'.original'))
Write-Output 'Registered desktop plugin. No session prompt sent.'
