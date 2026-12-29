#Requires -Version 7.0
param([switch]$CheckOnly)
$ErrorActionPreference='Stop'
# Narrow upgrade for the original public desktop packages. Never copy cordis.patch.yml
# from source, since installation adds this computer's MCP command to it.
$root=Join-Path $env:USERPROFILE '.dsh/plugins/dsh-whalenest'
$source=Join-Path $PSScriptRoot 'plugin'
$names=@('catalog.js','client.js','index.js','settings.js','dsh.plugin.json','package.json')
function Get-PluginFingerprint([string]$Folder){
  $text=[Text.StringBuilder]::new()
  if((Get-Item -LiteralPath $Folder).LinkType){throw 'Unexpected plugin directory link'}
  foreach($name in $names){
    $item=Get-Item -LiteralPath (Join-Path $Folder $name)
    if($item.LinkType -or $item.PSIsContainer){throw "Unexpected plugin entry $name"}
    [void]$text.Append([IO.File]::ReadAllText($item.FullName).Replace("`r`n","`n")).Append([char]0)
  }
  [Convert]::ToBase64String([Security.Cryptography.SHA256]::HashData([Text.Encoding]::UTF8.GetBytes($text.ToString())))
}
if(!(Test-Path -LiteralPath "$root/cordis.patch.yml")){throw '找不到已安装的微光小屋，请在全新环境使用 install.ps1。'}
$old=Get-PluginFingerprint $root
$new=Get-PluginFingerprint $source
if($old -ceq $new){Write-Output '已是当前版本，无需更新。';return}
if($old -cnotin @('sIpXJaU0nJRQq36diPPppXkvb7xeBVejElg3o5iMxyQ=','lSWAbZW+zSVL2icR/Y5SpC9ks9lL6y2LtluSXYjyi74=')){
  throw '仅支持未修改的 0.32.0 和 0.32.1 公开版。未改动现有插件或资料。'
}
if($CheckOnly){Write-Output '检查通过。将只替换 6 个插件程序文件并保留备份。';return}
if(Get-Process -Name 'DeepSeek Harness' -ErrorAction SilentlyContinue){throw '请先从系统托盘退出 DSH。'}
$backup=Join-Path $env:USERPROFILE ('.whalenest/plugin-backups/'+[guid]::NewGuid())
New-Item -ItemType Directory -Path $backup|Out-Null
foreach($name in $names){Copy-Item -LiteralPath (Join-Path $root $name) -Destination $backup}
if((Get-PluginFingerprint $backup) -cne $old -or (Get-PluginFingerprint $root) -cne $old){throw '备份校验未通过，插件未更新。'}
$changed=@()
try{
  foreach($name in $names){
    $changed+=$name
    Copy-Item -LiteralPath (Join-Path $source $name) -Destination (Join-Path $root $name) -Force
  }
  if((Get-PluginFingerprint $root) -cne $new){throw '新版本校验未通过。'}
}catch{
  foreach($name in $changed){Copy-Item -LiteralPath (Join-Path $backup $name) -Destination (Join-Path $root $name) -Force}
  throw
}
Write-Output "插件已更新，请启动 DSH。原程序备份位于 $backup"
