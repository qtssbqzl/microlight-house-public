#Requires -Version 7.0
$ErrorActionPreference='Stop'
$workspace=Split-Path -Parent $PSScriptRoot
$root=Join-Path $workspace ('.lab\first setup '+[guid]::NewGuid())
$desktop=Join-Path $root '.dsh\profiles\desktop'
New-Item -ItemType Directory -Path (Join-Path $desktop 'node_modules') -Force | Out-Null
$profileFile=Join-Path $desktop 'package.json'
$initial='{"dependencies":{},"dsh":{"profile":{"bundles":[]}}}'
[IO.File]::WriteAllText($profileFile,$initial)
$old=$env:USERPROFILE
try{
 $env:USERPROFILE=$root
 $installer=Join-Path $workspace 'install.ps1'
 $pkg=Join-Path $root '.dsh\plugins\dsh-whalenest'
 & $installer -CheckOnly
 if((Test-Path -LiteralPath $pkg) -or [IO.File]::ReadAllText($profileFile) -ne $initial){throw 'Dry run wrote to the test profile'}
 & $installer
 $profileData=[IO.File]::ReadAllText($profileFile)|ConvertFrom-Json
 if($profileData.dsh.profile.bundles[0] -ne 'dsh-whalenest'){throw 'Preset registration missing'}
 $patch=[IO.File]::ReadAllLines((Join-Path $pkg 'cordis.patch.yml'))
 $entry=$patch[-1] -replace '^          - ',''
 $config=($entry|ConvertFrom-Json).config
 if($config.serverName -ne 'whalenest' -or $config.args[2] -ne '--allow-setup'){throw 'Missing scoped MCP declaration'}
 $mcpArgs=$config.args
 if($mcpArgs[0] -ne (Join-Path $pkg 'mcp.mjs') -or $mcpArgs[1] -ne (Join-Path $root '.whalenest\desktop\transport.json')){throw 'Unexpected configuration path'}
 $reply='{"jsonrpc":"2.0","method":"tools/list","id":1}' | & $config.command @mcpArgs
 if($LASTEXITCODE -or !$reply -or ($reply|ConvertFrom-Json).result.tools.Count -ne 0){throw 'Tools available before pairing'}
 $again=$false
 try{ & $installer }catch{ $again=$_.Exception.Message -match 'Already installed' }
 if(!$again -or (Test-Path -LiteralPath $mcpArgs[1])){throw 'Unexpected state change on second install'}
 Write-Output 'PASS clean profile dry run, scoped registration, inactive MCP and duplicate install refusal'
}finally{$env:USERPROFILE=$old}
