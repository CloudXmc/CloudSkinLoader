# 修改前检查（2026-12-01）

目标：Minecraft 26.3 / Fabric，发行号保持 15.3.1-r3，配置协议保持 15.1 / 41。

已确认 must_fix：
- 入口与调用链：Fabric MixinConfigPlugin.preApply → TransformerBootstrap.transformTargetClass → SkinTexturePatch 的 skin-texture-downloader.then-compose → 将 CompletableFuture.supplyAsync 的 owner 改为 TextureDownloader。
- 冲突方：正式发布的 tweakermore-v3.33.3-beta.1-mc26.3.jar，PlayerSkinTextureMixin.playerSkinBlockingLoading_blockingTextureDownloading 的 ModifyExpressionValue 必须找到原 CompletableFuture.supplyAsync(Supplier, Executor)。
- 当前上下文：客户端类加载 / Mixin 转换阶段，不是 Folia Region 线程。配置布尔值在运行期才判断，关闭选项无法避免注入失败。
- 数据边界：ASM ClassNode/MethodNode；执行期仍将 Supplier/Executor 交给 TextureDownloader，并保留原生图像所有权、15 秒截止、16 MiB 上限、取消关闭流。
- 资源终止：保持既有 Transfer.finish / abort 和 NativeImage.close 路径；本次不新增任务、缓存、线程或运行时依赖。
- 修复范围：复用现有 replaceInstructionSafely 保留原调用注入锚点；实际下载仍走安全实现，不通过禁用 Tweakermore 或降低其 require 参数来掩盖问题。
- Folia 八项规则：本项目为客户端模组，无 Bukkit/Folia 调度、物品事件、服务端库存或 teleport 入口，均不适用。并发与生命周期在相关下载链上核查。

uncertain：用户没有提供实际崩溃堆栈；此定位基于源码与正式第三方 JAR 的可复现冲突。不能断言消除所有整合包崩溃。playerSkinBlockingLoading 开启时的完整录像/渲染阻塞语义须另行验证，不能把启动兼容等同该功能的完整支持。

版本不变为用户本次明确要求，优先于每次构建更新版本号的通用规定。
