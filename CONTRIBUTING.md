# 参与开发

## 目录

- `plugin/` 包含 DSH 控制台、陪伴预设、MCP、通信、存储和运行统计。
- `mobile/` 包含 Android 客户端与 OpenGL ES 小屋。聊天页与小屋使用同一条通道。
- `art/` 包含通用图标、聊天素材绘制和社区家具示例。
- `test/` 包含 Java 手机端测试、Node 测试和隔离 DSH 模拟模型。
- `tools/` 包含发布前检查与导出脚本。根目录的导入脚本仅用于离线数据副本，不属于安装步骤。

## 本地测试

在 Windows 的 PowerShell 7 下使用 Node.js 24、JDK 17、Android SDK 34。先设置 `JAVA_HOME` 和 `ANDROID_HOME`。完整套件需准备 `org.json:json:20240303`，可设置 `JSON_JAR` 指向该文件，或使用本机 Gradle 缓存中的同版本 JAR。测试不会自动下载依赖。

```powershell
node --test test/plugin.test.mjs test/care.test.mjs test/ownership.test.mjs
./test-all.ps1
./build-media.ps1
```

如需隔离 DSH 测试，请初始化一次桌面环境，设置 `WN_CLI` 为已安装 DSH 目录下 `resources/runtime/cli/bin/dsh.cmd` 的完整路径，再运行下列命令。模拟模型在回环地址运行，测试会创建独立的配置、临时资料和测试联接。运行时不需要绑定真实会话或填写真实密钥。

```powershell
./test-all.ps1 -WithDsh
```

设备上请重点检查 Android 14 部分图库权限、多图断线重试、后台收信、滚动截图、模型导入、照片墙与加密恢复。反馈只用虚构数据。

## 提交与导出

仓库只收录审核过的源文件和指定的发布资产。新增文件时同时更新 `tools/source-files.json` 和 `.gitignore`，再按路径暂存。一并提交功能、测试和相关文档。仅允许发布清单中逐项校验的图标、手机精模和公开签名 APK。切勿提交本机配置、其他模型、用户信息、签名私钥和调试包。

```powershell
git diff --cached --check
node tools/check-release.mjs
./tools/export-source.ps1
```

检查脚本核对暂存区文件、模式、大小、UTF-8、内部文档链接、版本和部分常见敏感数据。导出脚本从核验过的 Git 树生成全量源码包和独立电脑端包，并附 SHA-256 校验文件。自动检查之后仍需人工检查差异、资源来源和许可证。请保留首次公开仓库的独立历史。
