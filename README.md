<h1 align="center">
  <img src="assets/icon.svg" width="200" alt="EhViewer">
  <br>EhViewer
</h1>

<p align="center">
  <a href="https://github.com/Nekozuka-Hibiki/EhViewer/actions/workflows/ci.yml"><img src="https://github.com/Nekozuka-Hibiki/EhViewer/actions/workflows/ci.yml/badge.svg" alt="CI"></a>
  <a href="https://github.com/Nekozuka-Hibiki/EhViewer/releases"><img src="https://img.shields.io/github/v/release/Nekozuka-Hibiki/EhViewer" alt="Release"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-GPL--3.0-blue" alt="License"></a>
</p>

## 赞助

> [!IMPORTANT]
> 本项目是一个个人维护的增强分支，开发过程中大量使用了 AI 编程（vibe coding），消耗了好多好多 token 喵
>
> **如果这些改动让你的阅读体验更好，欢迎通过爱发电支持我继续维护和更新，这对我真的很重要！**
>
> [![爱发电 · 赞助支持](https://img.shields.io/badge/%E7%88%B1%E5%8F%91%E7%94%B5-%E8%B5%9E%E5%8A%A9%E6%94%AF%E6%8C%81-B15CFF?style=for-the-badge&logo=afdian&logoColor=white)](https://afdian.com/a/SyRadiant)

## 描述

基于 [EhViewer](https://github.com/ZhanZiyuan/EhViewer) 的个人增强分支

- [x] Material Design 3、动态取色与 Expressive 风格
- [x] 域前置直连与图片加载优化
- [x] 搜索支持上传图搜与智能标签补全
- [x] 阅读器支持双页、缩略图预览、自动翻页与连续阅读
- [x] 下载支持归档 Bot、已下载画廊更新与自动续传
- [x] 评论区与屏蔽支持按画廊 ID 屏蔽
- [x] 本地书库支持多格式归档阅读与在线元数据匹配
- [x] 备份与账号支持分类备份与 Cookie 登录

## 功能与改进

### 直连与图片

- 域前置直连，图床分流，失败 IP 自动冷却轮换，VPN 自动回退
- 封面双图床互为回退；阅读页卡住时自动换节点并支持重试
- 详情页缩略图优先加载首屏与前 60 张，其余后台补全进缓存，滑动或切后台自动暂停
- 超长超大图分块解码，GIF / 动态 WebP 交给系统解码器自然播放

### 搜索

- 支持上传图片到 E 站做相似搜索，截图、压缩或缩放过的图也能搜
- 搜索框支持智能标签补全：常用命名空间优先，英文标签、中文名与简介都能匹配，支持中文 / 日文汉字互搜，也能直接输入 `f:` 这类命名空间

### 阅读器

- 支持双页显示，首页可单独显示；宽跨页图自动独占并记住，配对重排，切模式或旋屏保位，可长按左右半区选页
- 进度条可选底部 / 左侧 / 右侧并调高度；横向缩略图预览条支持跳页与高亮，本地书库同样可用
- 自动翻页 / 滚动间隔支持 1–30 秒（默认 5 秒），菜单内悬浮胶囊可即时调速，手动操作或切后台自动暂停
- 页间距可分别设置：连续条漫「页间距」默认 15dp、双页「双页间距」默认 0dp
- 页码胶囊支持输入页码，或按 0% / 25% / 50% / 75% / 100% 快捷跳转
- 长按可放大并拖动平移、松手回弹，倍数与锚点可选；长按菜单自绘并带弹簧动画
- 连续阅读时首尾页再翻一次确认切换，自动保存双方进度，失败退回当前画廊

### 详情页与归档

- 点顶栏标题同时展示日文与英文原标题，支持划选复制或搜索选中内容
- 操作区提供「跳转」按钮直达页码或百分比；滑离首页后右下角提供「回到顶部」
- 缩略图大小每档均匀可调；日期按剩余宽度自动精简显示，空间不足时省略年份前两位与分钟
- 归档弹窗显示精确 GP 费用与体积，可切官方 / Bot 两档；Bot 独立设置页支持 Key 管理与每日自动签到
- 详情页「相似画廊」按清理后的标题做限定搜索，自动去掉括号噪声；标题不可用时退化到画师或上传者
- 收藏页多选可批量复制磁力链接，磁力种子偏好可选体积最大或时间最新，完成后提示成功与无种子 / 失败数量

### 下载

- 已下载的画廊上传者发布更新后，下载按钮变为「更新」，一键下载新版本并沿用下载分组；旧版本保留、不替换原下载，可手动删除
- 支持「启动时自动继续下载」（默认关），开启后自动恢复上次未完成的下载
- 下载遇到 E 站错误页（GP 不足、高峰时段、图片配额上限）时自动暂停全部下载并弹出对应通知

### 评论区与屏蔽

- 长按菜单支持复制、引用（`@[评论ID]` 可点击跳转）、屏蔽、编辑与投票；富文本样式保留
- 可批量收藏评论里的画廊，先预览识别结果再按收藏夹间隔加入防限流，实时查看进度并取消
- 支持「只看我」与「我」标记，已评论画廊封面显示「已评论」角标；关闭内嵌评论预览仍保留入口
- 屏蔽列表支持按画廊 ID 屏蔽，详情页菜单可一键「屏蔽此画廊」

### 本地书库

- 选择本地目录即可按文件夹层级浏览 zip / cbz / rar / cbr / 7z 等压缩包与图片文件夹：根目录显示文件夹，点进去以封面书架展示其中的归档，支持面包屑返回、搜索过滤与列表 / 网格切换
- 选目录先试扫验证；含归档的目录按归档展开（同目录散图忽略），纯图片文件夹显示为单本画廊
- 库内文件不重复复制，导入同名归档可选跳过 / 覆盖 / 另存，覆盖失败保留原档；索引与进度存在应用私有目录
- 后台对新导入或新扫描到的条目按标题、作者与页数综合置信度自动匹配在线信息，也可手动粘贴链接或搜索绑定、解除匹配
- 可批量「仅隐藏」（保留文件和进度、随时恢复）或彻底删除本地文件

### 备份与账号

- 10 类数据按需勾选打包 `.zip`，导入按分类合并不覆盖原有记录；不含登录态、目录授权等敏感项
- 登录页支持自动识别剪贴板与一键粘贴，校验失败自动清理；账号页可复制当前登录 Cookie 恢复里站会话

### 界面与体验

- 抽屉与列表项采用 Material 3 Expressive 样式；设置页卡片式分组；页间距、自动翻页间隔改为滑块并标注默认值；点按区域下拉附色块示意图；交互图标带无障碍描述
- 每日事件提醒可分别开关「黎明之时」与「HV 遭遇战」
- 调试日志集中到「隐私 → 调试日志」并可导出诊断 zip

## 截图

![screenshot-01](assets/screenshot-01.webp)

![screenshot-02](assets/screenshot-02.webp)

## 致谢

- [EhViewer](https://github.com/ZhanZiyuan/EhViewer)
- [EhViewer](https://github.com/seven332/EhViewer)
- [Mihon](https://github.com/mihonapp/mihon)
- [JHenTai](https://github.com/jiangtian616/JHenTai)
- [EhSyringe](https://github.com/EhTagTranslation/EhSyringe)
- [Ehviewer\_CN\_SXJ](https://github.com/xiaojieonly/Ehviewer_CN_SXJ)
- [EhViewer](https://github.com/UjuiUjuMandan/EhViewer)
- [EhViewer-art](https://github.com/FooIbar/EhViewer-art)

## 许可证

[GPL-3.0](LICENSE)
