#Requires -Version 7.0
$ErrorActionPreference='Stop'
Push-Location (Split-Path -Parent $PSScriptRoot)
try{
 $check=& node tools/check-release.mjs
 if($LASTEXITCODE -or $check -notmatch ' ([a-f0-9]{40,64})$'){throw 'Source review failed'}
 $tree=$Matches[1]
 $metadata=git show ($tree+':plugin/package.json') | ConvertFrom-Json
 if($LASTEXITCODE -or $metadata.version -notmatch '^\d+\.\d+\.\d+$'){throw 'Invalid package version'}
 $name='microlight-house-'+$metadata.version
 New-Item -ItemType Directory -Path dist -Force|Out-Null
 $file="dist/$name-source.zip"
 git archive --format=zip --prefix="$name/" --output=$file $tree
 if($LASTEXITCODE){throw 'Cannot archive reviewed source'}
 $digest=(Get-FileHash -Algorithm SHA256 -LiteralPath $file).Hash.ToLowerInvariant()
 Set-Content -LiteralPath "$file.sha256" -Value "$digest  $name-source.zip" -Encoding ascii
 $desktop="dist/$name-desktop.zip"
 git archive --format=zip --prefix="$name-desktop/" --output=$desktop $tree -- plugin install.ps1 update.ps1 LICENSE 安装与升级.md
 if($LASTEXITCODE){throw 'Cannot archive desktop plugin'}
 $desktopHash=(Get-FileHash -Algorithm SHA256 -LiteralPath $desktop).Hash.ToLowerInvariant()
 Set-Content -LiteralPath "$desktop.sha256" -Value "$desktopHash  $name-desktop.zip" -Encoding ascii
 Write-Output $check
 Write-Output "$desktop  $desktopHash"
 Write-Output "$file  $digest"
}finally{Pop-Location}
