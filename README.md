# 方舟助手 · CraftPilot

Minecraft 26.2 单人游戏助手。当前版本 **0.7.7**。

[下载独立模组](snapshots/builds/v0.7.7/CraftPilot-0.7.7+26.2.jar) · [版本记录](https://github.com/brohellow/CraftPilot/tags) · [配套模型 开心 Kaixin](https://github.com/brohellow/Kaixin)

## 0.7.7 更新

新增隔离普通生存的轨迹核验、隐藏测试鼠标隔离、独立本地验收和可选的地形评分试验。测试插件与模型权重不随正式 JAR 安装。正式游戏保留现有模型选择和急停方式。配套模型见[开心自然生存实验版](https://github.com/brohellow/Kaixin/tree/natural-field-20261227/models/natural-field-20261227)。

## 快速开始

在对应的 Fabric 实例安装独立版及匹配的 Cheesecake 依赖。按 **K** 打开面板，**J** 急停。选择本地执行可使用内置脚本。真人示范请打开 K → 真人示范，选一个主题后正常游玩，J 结束保存。原始记录保存在实例的 CraftPilotMemory/demonstrations 下。

## 模型选择

可选 [开心 Kaixin](https://github.com/brohellow/Kaixin#在方舟中选用开心)、本机 Ollama 模型或自定义兼容服务。K → 模型设置中填写地址，获取列表并验证。开心目前仅支持部分生存动作排序，不能替代通用规划和验收模型。权重与训练数据不随模组分发。使用其他模型无需安装开心。

## 项目导航

|目录|内容|
|---|---|
|[使用文档](docs/guides/)|操作说明、通关手册、[双仓库同步](docs/guides/GitHub同步说明.md)|
|[功能进度](docs/features/功能进度-0.7.3.md)|160 项原始清单的阶段记录|
|[模组源码](src/main/)|游戏执行、感知、面板和模型接口|
|[开发工具](tools/)|构建、打包、PCL 安装与隔离场景|
|[测试](tests/)|游戏夹具和工程检查|
|[模组版本](snapshots/builds/)|独立 JAR 和校验信息|
|[训练与数据](https://github.com/brohellow/Kaixin)|模型、脚本、真人示范、实验评测和训练版本|

## 开发

Windows、Python 与 JDK 25。项目根目录运行 python tools/build.py，整合包另运行 python tools/bundle.py。运行方舟隔离验收.cmd 以本机 Qwen 打开独立测试世界。旧版本安装包位于相应标签的 snapshots/builds 目录。0.3.0 只保留了模组包。
