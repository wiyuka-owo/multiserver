# MultiServer

在同一个 Minecraft 窗口里保持多个服务器和单人世界在线。

**安装：** Minecraft 1.21.11 / Fabric。将 MultiServer 和 Fabric API 放入当前实例的 `mods/`。从源码构建可运行 `gradlew.bat build`，成品在 `build/libs/`。

**使用：** 进入世界后按 **F6** 打开会话面板，在空闲位选择「单人游戏」或「连接服务器」。按 **Alt + ← / →** 切换会话。切回已缓存的服务器不会完整重载资源包；需要重载时保留原版动画。

**连接上限：** 服务器和单人世界共用连接位，默认 **4** 个，可设为 **1–64**。在 **模组菜单 → MultiServer → 配置** 中保存后立即生效。首次启动也会在当前实例生成 `config/multiserver.properties`；手动修改 `maxSessions` 后需重启游戏。

**可选模组**
- **Auth Me**：正版会话失效时，可用同一账号重新登录，再重试新服务器，无需断开其他连接。
- **Flashback 0.39.10**：在上述配置中设置 `recordingMode`。`all`（默认）独立录制每个会话，主动断开时询问是否保存；`foreground` 只录当前会话，切换时自动分段保存；`off` 不录制。录像位于当前实例的 `flashback/replays/`。请勿同时安装旧版 `multiserver_flashback_guard`。
