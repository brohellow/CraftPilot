# 方舟助手与开心的同步方式

本仓库只维护模组。原电脑在运行 python tools/build.py 成功后自动归档独立 JAR，版本标签以 v 开头。同版本重建使用 build 前缀，不覆盖旧包。单独制作整合包不会触发上传。原始演示、训练权重和训练历史由独立的 [Kaixin 仓库](https://github.com/brohellow/Kaixin) 管理。拆分前的历史提交和标签保持不变。

双击根目录的 GitHub补传.cmd 可重试模组推送。Kaixin 请在对应仓库内运行 python scripts/kaixin_sync.py。同步只允许预设的私有仓库，网络失败保留本机记录。设置环境变量 CRAFTPILOT_NO_SYNC=1 可暂停自动同步。新克隆默认关闭。本机开关分别为 .git/craftpilot-private-sync 和 .git/kaixin-private-sync。
