# 可选服务与依赖

本仓库提供项目源码、自绘矢量图标、程序绘制的聊天素材和示例资源生成器。DSH、Node.js、Java、Android SDK、Tailscale、模型服务和下面的可选依赖均不随源码分发。使用者自行安装或配置。

| 组件 | 作用 | 是否必需 |
| --- | --- | --- |
| DSH 桌面端 | 提供会话、模型和插件宿主 | 实际聊天需要，本机演示不需要 |
| Node.js 24、JDK 17 | 桌面插件、MCP、证书生成与测试 | 电脑端需要 |
| Android SDK 34 | 构建 Android 应用 | 构建需要 |
| org.json:json:20240303 | 让桌面 Java 测试能使用 JSON API | 仅完整测试需要 |
| ws | 可选的千问语音合成 WebSocket 客户端 | 仅使用对应服务需要 |
| ComfyUI | 使用单独配置的本机绘图工作流 | 可选 |

## 媒体扩展

默认配置不会启用合成和绘图工具。接口定义见 [generation.js](plugin/generation.js)、[media-profile.js](plugin/media-profile.js) 和 [mcp.mjs](plugin/mcp.mjs)。开发者可在隔离测试配置里使用 `generation.voice.provider` 为 `windows` 的本地语音路径。接入第三方服务时请自行提供模型、配置和资源许可，避免将它们写到仓库中。

千问语音需要对应的模型与音色、插件可解析的 ws 依赖以及进程环境变量 `WN_QWEN_API_KEY`。服务会收到待合成文字，可能产生费用。请勿在源码、截图、日志和问题报告中写入密钥。若无合成需求，可直接发送已有音频文件。

角色与家具支持从手机本地导入。请保留作者、来源及许可说明，资源包格式见[社区资源包](社区资源包.md)。
