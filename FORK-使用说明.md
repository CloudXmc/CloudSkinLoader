# CloudSkinLoader Fabric 同步说明

本次发行15.3.1-r3，以用户后发的`CloudSkinLoader-Client-Source-15.1-build41-r3-conflict.zip`为身份更新来源。目标仍为26.1、26.1.1、26.1.2、26.2、26.3。安装、构建与验证边界见README.md及交付报告。

新ID `cloudskinloader-bootstrap`、新Java包`cloudskinloader.*`与新数据目录`CloudSkinLoader`来自本次新源码；配置文件和日志文件名仍分别为`CustomSkinLoader.json`和`CustomSkinLoader.log`，不会自动迁移旧目录。Fabric 元数据明确以 breaks/customskinloader-bootstrap/* 拒绝旧 ID 任意版本；每个游戏实例只安装一个匹配版本。

固定11源、Cloudskin首源、配置覆写、User-Agent及brand `|cloudskinloader:15.1.41-r3|`均保留。发行号不替换协议版本。头像保留用户此前指定的512×512图片，SHA-256为`af49def7244216fdf333c1530a5d7c59a343a1bc8861bbe4ce557e1e7b0d7467`。

新来源原说明保存在`docs/upstream/FORK-使用说明-r3-conflict原文.md`，其中服务器Guard和旧构建状态仅为来源记录；这次没有修改、构建或交付服务端插件。保留GPL及原作者信息，未执行线上发布。
