# MultiServer

Minecraft **1.21.11 / Fabric** 客户端模组。在同一个游戏窗口中保持多个会话，用 **Alt + ← / →** 切换当前操作的服务器或单人世界。默认共 4 个连接位。

## 安装与使用

1. 将 `multiserver-0.1.0-alpha.9+local-slots.1.jar` 和 Fabric API 放入游戏实例的 `mods`，不要同时保留旧版 MultiServer
2. 正常进入第一个服务器或单人世界
3. 在暂停菜单中点击`服务器会话`
4. 空闲位左侧的`单人游戏`打开原版存档列表；右侧的`连接服务器`打开服务器列表。仅浏览或取消不会占用连接位
5. 按 **Alt + ← / →** 在已连接的会话间循环切换，也可按 **F6** 打开会话面板。连接位超过一屏时，用面板顶部的左右箭头翻页

## 修改连接位数量

首次启动会在**当前游戏实例**的 `config/multiserver.properties` 自动生成配置。例如要同时保留 8 个会话：

```properties
maxSessions=8
```

保存并重启游戏生效。可填 **1–64** 的整数；缺项、无效或越界时回退为 **4**，不会覆盖已有文件。单人存档和远程服务器各占一个连接位；调高上限不会预先启动世界，但实际同时在线的世界越多，占用的内存和 CPU 越多。

## 构建

```powershell
.\gradlew.bat build
```

可安装的模组位于 `build/libs/multiserver-0.1.0-alpha.9+local-slots.1.jar`

开发客户端：

```powershell
.\gradlew.bat runClient
```

## 集成测试

```powershell
.\scripts\test-integration.ps1
```
