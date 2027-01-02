<p align="center">
  <img src="Art/preview.png" width="256" height="256" alt="PZ Avatar">
</p>

# PZ Avatar

在 Project Zomboid 中使用自己的 VRChat Avatar。支持原版等距视角和可选的 Viewpoint 第一人称视角、表情圆盘、换装、物理骨骼、动态光照、动作和多人外观同步。

**适用版本**  Project Zomboid Build 42.23，必须安装 [ZombieBuddy 2.3.4 或以上](https://steamcommunity.com/sharedfiles/filedetails/?id=3619862853) 及其加载器。使用 [Viewpoint 0.1.7.2](https://steamcommunity.com/sharedfiles/filedetails/?id=3809306528) 时自动启用视角适配。

## 下载

可直接[订阅 Steam 创意工坊版](https://steamcommunity.com/sharedfiles/filedetails/?id=3868012186)，或用下方 ZIP 手动安装。两种方式只启用一种，升级后请完全重启游戏。

| 使用者 | [v0.8.3 发布附件](https://github.com/AIRsLight/PZAvatar/releases/tag/v0.8.3) |
| --- | --- |
| 玩家和服务器 | [PZAvatar-0.8.3.zip](https://github.com/AIRsLight/PZAvatar/releases/download/v0.8.3/PZAvatar-0.8.3.zip) |
| Unity 角色作者 | [PZAvatar-0.8.3.unitypackage](https://github.com/AIRsLight/PZAvatar/releases/download/v0.8.3/PZAvatar-0.8.3.unitypackage) |

本体和 Unity 插件均不附带角色模型。可单独订阅已授权的角色包，也可在 Unity 中导出自己的角色。没有角色时继续显示原版人物。

**0.8.3** 改进了家具坐姿、Viewpoint 进食时的左手挂点和视角切换时的角色恢复。已有角色无需重新导出。[查看更新说明](docs/Guide.md)

从 0.8.0 起，Unity 导出器默认对模型和动作做 Deflate 无损压缩。请先升级游戏端再使用压缩包，已有的未压缩角色可以继续使用。需要给旧版玩家导出时，取消勾选 **Tools → PZ Avatar → Compress exports (Deflate)**。

**F8 → 设置 → VRC Base 移动** 只控制 PZ 运动状态触发的自动动作替换。开启时地坐使用角色的趴姿，关闭时保留游戏原动作。两种设置都支持换装、表情、手动固定姿势和舞蹈。

## 快速安装

1. 退出游戏。升级时先停用旧版 `PZAvatarBridge` 和 `PZAvatarViewpoint`，保留 `Zomboid\AvatarBridge` 下的角色和设置。
2. 安装 ZombieBuddy。工坊用户订阅主模组即可。手动安装时用发布 ZIP 中的 `mods\PZAvatar` 整体替换 `%USERPROFILE%\Zomboid\mods\PZAvatar`，避免残留旧版 JAR。GitHub 自动生成的源码压缩包不含编译后的 JAR。
3. 启用 **PZ Avatar**，模组 ID 为 `PZAvatar`。需要第一人称时再启用 Viewpoint。重启游戏，按 ZombieBuddy 的提示核对并批准 Java 模组。
4. 按 **F8 → 切换 Avatar** 选择角色，右上角进入角色原有菜单。新下载的角色可点击“刷新”。**设置 → 多人安全** 可分别控制其他玩家的角色、动画、灯光、粒子和音效，默认全开。

服务器和客户端启用相同版本的 `PZAvatar` 及必需依赖。服务器列表中将旧的两个 ID 替换为 `PZAvatar`。双方拥有相同的角色文件才能互见。只同步外观标识和参数，角色文件由独立资源包分发。同步上限为 256 位。

## 导出角色

将 Unity 资产包导入角色工程，选中场景中带 Humanoid Animator 的根对象，执行 **Tools → PZ Avatar → Export selected avatar...**。将同名的 `.pza` 和 `.pzam` 放入 `%USERPROFILE%\Zomboid\AvatarBridge\avatars`。使用 Modular Avatar 的工程需要可正常运行的 NDMF。已在 Unity 2022.3.22f1 验证。

- [使用指南](docs/Guide.md) 涵盖外观、游戏状态参数、动作、着色器和已知限制。
- [独立工坊角色包](Workshop/README.md) 提供纯资源包模板、打包工具与 Lua 注册示例。
- [构建与验证](docs/Build.md) 说明从源码生成两个发布附件的方法。
- [模组源码](Source) · [运行文件](mods/PZAvatar) · [Unity 导出器](Unity/Editor) · [离线测试](Tests)

仅分发有权再发布的资源。菜单中的 Lucide 图标附带[许可说明](mods/PZAvatar/42/media/ui/PZA/Lucide-LICENSE.txt)。
