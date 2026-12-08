# Tweakermore 启动冲突修复说明

日期：2026-12-01。目标：Minecraft 26.3 Fabric 客户端。
发行版本保持 **15.3.1-r3**；配置协议 **15.1 / build 41**、r3 brand、模组 ID 和配置键均未修改。

## 已定位并复现的问题

关闭 `playerSkinBlockingLoading` 后，Tweakermore 仍会在客户端类加载时校验其 Mixin 注入点。原 CloudSkinLoader 的 `SkinTexturePatch` 把原版 `CompletableFuture.supplyAsync(Supplier, Executor)` 直接改为 `TextureDownloader.supplyAsync`，使 Tweakermore 的 `PlayerSkinTextureMixin.playerSkinBlockingLoading_blockingTextureDownloading` 找不到必需的调用点。

使用正式 `tweakermore-v3.33.3-beta.1-mc26.3.jar`、malilib 0.30.2、Fabric Loader 0.19.5、Java 25.0.4 与 Mojang 官方 26.3 客户端，原源码构建包实际复现：

```text
InjectionError: Critical injection failure:
playerSkinBlockingLoading_blockingTextureDownloading ... (0/1) succeeded.
```

这发生在选项开关执行前，能够解释截图所述关闭功能仍崩溃的情况。用户未提供原始崩溃日志，因此只能确认本次复现的这一类故障，不能推断用户整合包中的全部故障。

## 修改内容与适用范围

唯一生产代码变更位于 `Bootstrap/Core/src/main/java/cloudskinloader/bootstrap/transformer/patch/SkinTexturePatch.java`：改用项目已有的 `replaceInstructionSafely`，保留原版调用作为第三方注入定位分支，实际执行仍跳转到安全下载实现。

保留 15 秒下载截止、16 MiB 限额、取消传播、流关闭和原生图像清理；不重复发起下载。不修改第三方 JAR、不禁用 Tweakermore，也没有降低其必需注入次数检查。没有新增生产依赖、任务、缓存或线程。

**本修复针对关闭 `playerSkinBlockingLoading` 后仍出现的启动注入错误。该选项请保持关闭。** 保留的原版调用是兼容定位分支；Tweakermore 注入到该分支的纹理阻塞包装不会作用于实际的安全下载分支。因此，不能把本补丁当作开启该功能时完整录像、渲染阻塞语义的支持声明。

本工程是 Fabric 客户端模组，Folia/Bukkit 服务端调度和事件规则不适用。用户明确要求版本不变，优先于通用的迭代版本递增约定。

## 本次实际验证

| 检查 | 结果 |
| --- | --- |
| Core JUnit | 49 项，0 失败、0 错误、0 跳过 |
| Common JUnit | 152 项，0 失败、0 错误、0 跳过 |
| 新增回归 | Core 中包含 3 项：静态下载、实例下载、先注入第三方代码；定位点保留、安全路径执行且 Supplier 仅执行一次 |
| Mojang 官方 26.3 字节码验证 | 231 项，0 失败、0 错误；涵盖 18 条规则、12 个目标类的转换及链接检查 |
| 修复前正式第三方 JAR 联合类加载 | 退出码 1，复现上述 Tweakermore InjectionError |
| 修复后正式第三方 JAR 联合类加载 | 退出码 0，`TWEAKERMORE_LINK_OK`；实际断言纹理和档案两项 Tweakermore Mixin 均已注入 |
| JVM 验证 | 联合类加载使用 `-Xverify:all` |
| 26.3 成品构建 | 成功 |

测试未启动 Minecraft Main、游戏窗口或 GPU；未进行实际登录、进服、皮肤站请求、录像和游戏内渲染测试。未重新验证其他 Minecraft/Fabric/Tweakermore 版本。

新增真实联合测试入口：`verification/smoke/Run-TweakermoreLinkSmoke.ps1`。参数包括 JavaHome、RuntimeClasspathFile、ClientJar、CloudSkinLoaderJar、TweakermoreJar、MalilibJar、ReportDirectory。classpath 文件需列出对应官方游戏运行库及 Fabric Loader/Mixin 的绝对路径；第三方 JAR 和游戏本体不随源码包分发。

网络限制导致原工程默认的 raw.githubusercontent.com 构建元数据入口无法访问。本次通过 Mojang/Fabric 官方元数据使用已有 `minecraft_manifest` / `fabric_manifest` 构建参数，无修改工程依赖声明。构建命令为：

```powershell
.\gradlew.bat :Bootstrap:Core:test :Common:test :Bootstrap:fabric26_3Jar :verification:writeVerificationClasspath --no-daemon -Pminecraft_manifest=<官方26.3元数据.json的路径> -Pfabric_manifest=<官方Fabric0.19.5 profile.json的路径>
```

## 三轮检查

1. 功能与范围：只改动下载转换相关生产代码；新增测试、复现脚本和说明。版本文件、品牌、配置、模组 ID、默认功能均未更改。开启第三方阻塞功能的限制已明确披露。
2. 兼容与性能：正式第三方注入通过；静态/实例 JVM 回归通过；单次 Supplier 调用，无新增等待或同步 IO。Folia 线程检查不适用于此客户端模组。
3. 生命周期：复用原有安全下载，取消与流/图像释放路径保留；不新增常驻资源；Common 运行负载 JAR 与修复前完全相同。

## 使用

退出游戏，将原来的同版本 CloudSkinLoader JAR 替换为本次成品，mods 中只保留一份 CloudSkinLoader。保持 `playerSkinBlockingLoading` 关闭，再启动 Minecraft 26.3。版本号相同是本次要求，文件 SHA-256 用于区分构建。

GPL 和原作者信息已保留。源码包不包含游戏本体、第三方模组、构建缓存或测试桩成品。