# CloudSkinLoader · 来源与迁移记录

- 整理日期：2026-12-09
- 维护组织：[CloudXmc](https://github.com/CloudXmc)
- 本次范围：仓库拆分、文档与导航、元信息；未进行功能开发或版本升级。
- 验证范围：Git 对象与目录映射、文档路径、公开状态；没有据此宣称构建通过或通过实服测试。
- 原始迁移仓库：[local-projects-20261208](https://github.com/CloudXmc/local-projects-20261208)
- 固定来源提交：`e08bb5bf0abb7a398c035417bc46e250faf25cc4`
- 默认源码路径：[`sources/codex-c/2026-12-01/files-mentioned-by-the-user-cloudskinloader/work/CloudSkinLoader-Fabric-26.3-15.3.1-r3-source`](https://github.com/CloudXmc/local-projects-20261208/tree/e08bb5bf0abb7a398c035417bc46e250faf25cc4/sources/codex-c/2026-12-01/files-mentioned-by-the-user-cloudskinloader/work/CloudSkinLoader-Fabric-26.3-15.3.1-r3-source)

## 快照索引

每个快照分支保留对应目录的原始 Git tree；默认分支在选定快照上增加组织文档，并去掉构建缓存、临时工作目录等。原始全量快照仍可通过下表链接恢复。

| 分支 | 版本标识（来自构建文件） | 原始源码路径 | 原始树 SHA |
| --- | --- | --- | --- |
| [migration/20261208/001](https://github.com/CloudXmc/CloudSkinLoader/tree/migration/20261208/001) | 未单列 | [源码](https://github.com/CloudXmc/local-projects-20261208/tree/e08bb5bf0abb7a398c035417bc46e250faf25cc4/sources/codex-c/2026-12-01/files-mentioned-by-the-user-cloudskinloader/work/CloudSkinLoader-Fabric-26.3-15.3.1-r3-source) | `68e81f0a2f4db8cb83842dfd37963d5e25290aa6` |

## 原历史与许可证

快照分支是导入起点，不冒充原项目的完整提交历史。原 Git bundle / Git 状态附件仍保留在[迁移发行页](https://github.com/CloudXmc/local-projects-20261208/releases/tag/migration-20261208)，对应关系见原仓库的 `migration/history-manifest.json`。原许可证、作者、NOTICE 与资源署名保持原样；缺少明确授权的部分不因公开而自动获得新的许可证。

## 兼容与构建边界

本次未运行项目构建或 Folia 实服测试，既有文档中的历史验证仅适用于其注明的版本。Folia/Paper 26.3 与 1.21.11 等版本不能相互代替；`folia-supported: true` 只允许加载。原工作流作为源码保留，新建迁移仓库暂未启用 Actions，启用前应核对任务、依赖与发布目标。
