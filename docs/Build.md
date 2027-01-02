# 构建 PZ Avatar

在仓库根目录使用 Windows、PowerShell 7.4 或更高版本和 JDK 21。把 JDK 的 `bin` 目录加入 PATH，使 `jar.exe` 可用。用游戏自带的 Java 运行 [ECJ 3.44.0](https://repo.maven.apache.org/maven2/org/eclipse/jdt/ecj/3.44.0/ecj-3.44.0.jar)。本地安装需包含 PZ 42.23 的 `projectzomboid.jar`、`ZombieBuddy.jar` 和独立的 `Viewpoint.jar` 0.1.7.2。

编译时引用 Viewpoint 的渲染接口。玩家运行时仅强制依赖 ZombieBuddy 2.3.4 或以上。发布包不含第三方 JAR、模型和个人测试数据。

## 编译与启动测试

按本机路径修改下列参数。构建写入 `mods/PZAvatar/42/media/java/client`，测试临时文件在 `work`。

```powershell
$steam = 'D:\SteamLibrary\steamapps'
$build = @{
    Game = "$steam\common\ProjectZomboid"
    Viewpoint = "$steam\workshop\content\108600\3809306528\mods\Viewpoint\42\media\java\client\Viewpoint.jar"
    Ecj = 'D:\Tools\ecj-3.44.0.jar'
}
.\Build.ps1 @build -Smoke
```

`-Smoke` 不要求提供任何角色。它检查模组清单、封面与图标尺寸、ZB 补丁签名和打包后的 JAR。在两个临时 JVM 中分别用无 Viewpoint 和有 Viewpoint 的类路径检查空库回退、补丁发现和跨存档切换。测试用的 `session.jar` 只在临时 JVM 使用，不随模组发布。

## 生成发布文件

```powershell
.\Package.ps1 -Unity 'C:\Program Files\Unity\Hub\Editor\2022.3.22f1\Editor\Unity.exe' -CheckImport
```

脚本从 `mod.info` 读取版本，只将游戏运行文件和工坊预览放入 ZIP。Unity 在独立的临时工程里从 `Unity/Editor` 和配套 `.meta` 导出插件。`-CheckImport` 将插件导入另一空工程，逐项检查导入文件。输出为 `outputs/PZAvatar-<版本>/` 下的 ZIP 和 Unity 资产包。已有同名发布目录时，使用 `-Destination` 指定另一个输出位置。

## 带角色的回归

下面的测试数据由开发者在本地提供。请勿将角色资源、导出报告、测试图或原始 Unity 工程提交到仓库。

| 参数 | 验证内容 |
| --- | --- |
| `-Pack` | 传入测试角色的绝对路径，执行启动测试、OpenGL 预览、光照、物理帧率、骨盆、Lua 和协议检查。图像阈值按 Sophina 4 测试包校准 |
| `-SophinaTests` | 增加依赖此测试包参数名的菜单、透明、物品栏、多人和网络检查。可再传 `-LegacyPack` 指向无 FX 的老包 |
| `-RigPacks` | 多个正式导出文件。配合 `-MotionDir` 和 `-IdleTests` 检查强制动作、自动替换、原生待机、地坐、家具坐姿、握持和旋转镜头时的进食挂点 |
| `-ProviderFixtures` | 依次传入两套测试角色的模型和动作，例如 `@('D:\Test\sophina.pza','D:\Test\sophina.pzam','D:\Test\airSport.pza','D:\Test\airSport.pzam')`。验证独立资源包、Lua 注册和两个客户端之间的互见与缺包回退 |
| `-EffectFixture`、`-MaterialFixture`、`-StatusFixtures`、`-AttachmentPacks` | 分别验证组件效果、材质、状态参数和 MA Bone Proxy。后两项接收数组 |

以上参数都与 `-Pack` 一起使用。生成专项测试包时，把 `Tests/Unity` 对应的 Probe 脚本放入测试工程副本的 Editor 目录。设置 `PZA_SCENE`、`PZA_NAME` 和 `PZA_FIXTURE` 为场景路径、根对象名和输出文件绝对路径，再运行对应的 `EffectProbe.Run`、`MaterialProbe.Run`、`StatusProbe.Run` 或 `AttachmentProbe.Run`。

当 `-Pack` 和同名动作文件都在 `-MotionDir` 下，并提供了 `-RigPacks` 时，构建还会用工坊工具压缩一份副本，验证跨语言解压、混合配对、异步切换和异常输入。建议使用带动作的未压缩角色作为原始测试包。

压缩文件以 ASCII `PZC1` 开头，随后依次存储小端 32 位原始长度、32 字节原始内容 SHA-256 和单段原始 DEFLATE 数据流。模型上限为 384 MiB，动作上限为 27 MiB，均按解压后计算。游戏仅在发现角色时使用头部指纹索引，实际加载还会验证解压后的长度、内容指纹和原有文件结构。

测试通过本机游戏类、真实 OpenGL 和内存中的 PZ 网络表序列化执行。正式服务器、真实双客户端和其他第三方渲染组合需要另行实测。
