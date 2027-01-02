# PZ Avatar 独立工坊角色包

适用于 Build 42.23 和 PZ Avatar 0.8.0 及以上版本。主模组 ID 为 `PZAvatar`，必须安装 ZombieBuddy。角色包与主模组独立发布，只放获得再发行许可的模型、贴图、音效和动作。本工具没有上传或订阅功能。

已有资源包继续沿用 `media/PZAvatarBridge/avatars` 及 `PZARegisterAvatar`。如果旧版角色模组手动写了 `require=\PZAvatarBridge`，升级时将它改为 `require=\PZAvatar`。纯资源包可继续省略此依赖。

PZA7 将短音效、粒子定义和光源写入角色文件。更新后重新分发同名的 `.pza` 与 `.pzam`，并提醒玩家使用 0.6.0 或更高版本。在 F8 → 设置 → 多人安全中可以单独关闭他人的角色、动画、光源、粒子或音效。

## 玩家互见

双方客户端安装主模组和依赖，服务器启用主模组及其最新的 Lua 中继。订阅并下载相同版本的角色包，打开 **F8 → 切换 Avatar** 选择要使用的角色，并开启“同步外观”。两人可以选不同的角色。每一方只需要在自己的库里有对方正在使用的模型。

采用标准目录的工坊资源包，在 Steam 将安装目录提供给游戏后即可发现，无需服务器为每个角色启用脚本。进存档时自动扫描。中途订阅请等 Steam 下载完，再点“切换 Avatar”中的“刷新”。若 Steam 仍未把安装目录提供给游戏，请重启游戏。非 Steam 本地模组需要启用，才能被游戏列入已加载模组。

模型按解压后的 `.pza` 内容的 SHA-256 识别。文件名、模组名、列表顺序和盘符不影响互见。同名但内容不同的包不会互相冒用。没有匹配包、包版本不同或对方关闭广播时显示原版人物。文件补齐并刷新后，通常到下一次外观广播即可看到对方，正常间隔约 4 秒。动作文件校验失败时保留模型与 FX，使用游戏原有身体动作。

## 直接使用模板

`AvatarPack` 是工坊项目的根目录。换成唯一的模组文件夹名，同时更新 `42/mod.info` 内的 `id` 和名称，按需修改 `workshop.txt` 和 `preview.png`。预览图尺寸为 256×256。

```text
AvatarPack/
  workshop.txt
  preview.png
  Contents/mods/MyAvatarPack/
    42/mod.info
    common/media/PZAvatarBridge/avatars/
      ModelA.pza
      ModelA.pzam
      ModelB.pza
      ModelB.pzam
```

在 Unity 选中角色，正常导出到 `avatars`。每个角色的模型和动作文件使用同一基本名，直接放在目录里。脚本和清单都可省略。游戏实际选中的版本目录，如 `42/media/PZAvatarBridge/avatars`，也能提供文件。同一模组中，版本目录的同名模型优先于 common，配套动作请放在模型旁边。

## 从导出文件打包

在本工具所在目录运行 PowerShell。下面的命令只会新建一个本地工坊草稿，不会上传。把路径、ID 和标题换成自己的。

```powershell
.\New-AvatarMod.ps1 -ModId 'MyAvatarPack' -Title 'My Avatar Pack' -Pack @('D:\Exports\ModelA.pza','D:\Exports\ModelB.pza') -Destination "$HOME\Zomboid\Workshop"
```

使用 Windows PowerShell 5.1 或 PowerShell 7 和完整仓库，脚本复用 `Unity/Editor/AvatarCompression.cs`。不提供 `-Destination` 时输出到脚本旁的 `Staging`。脚本检查模型头和同名动作包内记录的模型指纹，拒绝重名和已有目标目录。没有动作包时会提示并继续。发布前请换上自己的预览图，确认标题、可见性和授权。不要把私人角色库、设置、Unity 工程或主模组的 JAR 放进角色包。

追加 `-Compress` 会仅对工坊目录中的副本进行 Deflate 无损压缩。已经压缩过的文件沿用原样。省略时保持源文件格式。使用压缩包的玩家需要 PZ Avatar 0.8.0 或更高版本，建议先更新本体再更新资源包。

## 现有模组用 Lua 注册

已有自定义目录的模组可以使用 [RegisterExample.lua](RegisterExample.lua)。例如模型位于 `common/media/models/MyAvatar.pza`，配套动作位于同一目录下的 `MyAvatar.pzam`。启用该模组后，在客户端 `OnGameStart` 调用。

```lua
Events.OnGameStart.Add(function()
    if PZARegisterAvatar then
        local ok = PZARegisterAvatar("MyAvatarPack", "media/models/MyAvatar.pza", "我的角色")
        if not ok then print("[MyAvatarPack] Registration failed") end
    end
end)
```

第一个参数是提供角色的已启用模组 ID，不是 Steam 数字编号。第二个参数从 `media/` 开始，用正斜杠，先查当前版本目录，再查 common。第三个参数是显示名称，传空字符串可沿用文件名。函数返回布尔值。重复注册会去重。绝对路径、上级目录和跳转到模组外部的链接会被拒绝。未启用的模组不会执行注册脚本，想让玩家只订阅就能用，请选择标准目录。

## 同步和更新

- 客户端只发送角色标识、参数类型和值。不会通过聊天或模组协议发送文件、路径或订阅清单，仍使用 256 位同步上限。
- 同一内容在私人库与模组中都有时，优先使用私人库名称和偏好。私人库缺少动作文件时可以使用模组附带的匹配动作。
- 更新模型时请一并更新动作包，所有希望互见的玩家应使用同一导出版本。模型内容变化后标识也会改变，需要重新选择新角色。只更新动作包时，刷新即可重新加载。
- 可通过 F8 刷新或进存档时重扫撤销已卸载的资源。选择过的角色若暂时缺失，会保留本地选择记录，恢复相同模型后可重新识别。
