# 更新记录

## 4.9（收尾版）
定位结论（未解决，如实记录）：
- GIF：GIF 已被相册索引（`local_media` 里 `image/gif` 2 条），但选图网格用
  `mime_type IN ("image/jpeg","image/heic","image/x-adobe-dng")` 白名单查询，GIF 不在其中；
  该查询走 `content://com.coloros.gallery.dataprovider.provider`，该 authority 不在相册清单、
  `dumpsys activity providers` 里也查不到，模块在所有已知 SQL 入口（SQLiteDatabase / *WithFactory /
  SQLiteQueryBuilder / ContentResolver）都拦不到它 ⇒ hook 层无解，只能改相册 APK。
- 实况照片：相册索引 `local_media` 没有 motion/live 相关字段，"实况"不是一等属性；
  且卡片是 launcher 原生 View / provider 视图，播放需要自建视频层（解析 JPEG 尾部 MP4 + 播放器），
  工作量 ≥ 改 APK。
- 已就绪但无输入的代码：`ImageEntity#setImageSrcInterval` + `ImageDecoder → AnimatedImageDrawable`
  GIF 渲染链保留在 4.0+ 的代码里，若将来输入打通即可生效。


## 4.0
- GIF 支持：hook `com.oplus.smartengine.entity.ImageEntity#setImageSrcInterval(ImageView, src)`，
  src 为 gif 时用系统 `ImageDecoder` 解出 `AnimatedImageDrawable` 直接塞进 ImageView 并跳过原 Coil 加载
  （该版本 Coil 2.x 未打包 GIF 解码器，所以原先只出首帧）
- 开关沿用「GIF / 实况」配置位（gif=true 生效）


## 3.6
- 透明度最终方案：界面获得焦点时遍历 View 树，命中
  `launcher3.card.*`（桌面原生卡片）/ `LauncherAppWidgetHostView` / `WrapWidgetViewContainer` /
  `cardcontainer.*` / `AssistantScreenCard*`
- 修掉 3.4 误伤：`WidgetContainer` 宽匹配会命中 `ShortcutAndWidgetContainer`（桌面/停靠栏图标容器），已移除
- 诊断日志：`alpha target:` / `workspace item:`（可看清桌面每个格子的 View 类）

## 3.5
- 收窄类名匹配，修复 Dock、文件夹、图标被一起透明的问题


## 3.4
- 透明度改为「界面获得焦点时遍历 View 树」统一设置：
  命中已知卡片类，或类名匹配 `launcher3.card.` / `WidgetHostView` / `WidgetContainer` / `cardcontainer` / `AssistantScreenCard`
- 覆盖桌面自选照片小组件、卡片中心里的各类卡片

## 3.3
- 新增 View 树遍历（sweep）机制


## 3.2
- 桌面卡片是**原生**实现（`com.android.launcher3.card.LauncherCardView`，194 个子类），不是 AppWidget：
  新增 hook 该基类构造器 → 所有桌面卡片实例创建时设 alpha
- 增加诊断日志 `desktop view: <类名>`（每种一行，最多 40 行），用来确认真实卡片类


## 3.1
- 撤销 3.0 里对 `View#setAlpha` 的全局拦截（桌面小组件在多次强停后消失，虽未证实是该 hook 导致，但风险太高）
- 改为只改 `CustomLauncherAppWidgetHostView#animateWdigetAlpha(float)` 的动画目标值

## 3.0
- 尝试拦截 `View#setAlpha` 覆盖桌面 inflate 动画（已撤销）

## 2.9
- 桌面小组件透明度：改为 hook launcher 自己的宿主子类
  `com.android.launcher3.widget.CustomLauncherAppWidgetHostView` / `LauncherAppWidgetHostView` 的构造器
  （`AppWidgetHostView#setAppWidget` 与 `AppWidgetHost#createView` 在 ColorOS 桌面上都没被调用）

## 2.8
- 补 `AppWidgetHost#createView` 注入点

## 2.7
- 修复说明页残留的「适配速览 17.0.54」文案（改为读取版本号 + 17.15.40）

## 2.6
- 新增两个开关：**速览页内的卡片也变透明**、**所有桌面小组件**
  - 关掉第一个 → 透明度只作用于桌面小组件
  - 打开第二个 → 桌面上所有 provider 的小组件都跟随透明度
- 配置通道扩展为 5 个字段（alpha/gif/motion/shelf/allwidget）

## 2.5
- 「重启速览 / 桌面」去掉二次确认，点一下直接执行

## 2.4
- 透明度扩展到**桌面小组件**：hook `AppWidgetHostView#setAppWidget`，按 provider 包名
  （`com.coloros.gallery3d` 等）给宿主 View 设 alpha —— 也就是桌面上的「自选照片」小部件
- 速览页内的卡片透明度保留

## 2.3
- 透明度换注入点：卡片类构造器 + `ViewGroup#onViewAdded`（只认 `cardcontainer.*` / `card.ui.*`）
  —— 原来 hook 的 `u(Context)` 在真机上从未被调用过
- 新增「重启速览 / 桌面」按钮：一键 force-stop 两个作用域进程，让模块立刻重新注入（需要 root 授权）

## 2.2
- 卡片透明度改为构造器注入
- 说明页加入重启入口

## 2.1
- 适配速览 **17.15.40**（170150040）：混淆名整体变化，重新定位
  - `hr.c` → `com.oplus.assistantscreen.drag.c`（计数 `b(int)`，加卡 `a(IIZ)`）
  - `Nv.O` → `com.oplus.card.display.domain.w`（`c(IIII,From,Integer,Bundle)`）
  - `Nv.d.b` → `com.oplus.card.display.domain.b#c`
  - 卡片根 View：`mp.r#s` → `cardcontainer.ui.{y,i0,CardStoreCardView}#u(Context)`
- 修复误伤：通用规则只作用于 `com.oplus.* / com.coloros.* / com.heytap.*`，
  不再 hook `android.widget.*`（之前把 TextView 全挂了，还改坏了桌面的 integer 资源）
- 移除 `Resources.getInteger` 全局改写

## 2.0
- 改名：速览卡片解锁 → **速览拓展**（Shelf Ext），包名与签名不变，覆盖升级
- 新增**卡片透明度**：模块里 0–100% 滑块，hook `mp.r#s` / `mp.r#P` 给卡片根 View 设 alpha
- 新增配置通道：模块 App 用 `SettingsProvider` 暴露 `alpha / gif / motion`，速览侧 5 秒缓存读取
- 作用域新增 `com.android.launcher`、`com.oplus.ohome`（速览卡片由桌面进程渲染）
- GIF / 实况照片：完成调研（选择器与卡片配置在「相册」App，Coil 缺 GIF 解码器），下个版本实现

## 1.4
- 改名：ShelfMax → 速览卡片解锁（包名不变，覆盖升级不丢作用域）
- 新图标：双照片卡 + 加号徽章，含自适应图标（5 档 mipmap + anydpi-v26）
- 说明页重做：渐变头图、运行状态、三步指引、排查命令一键复制、打开 LSPosed / 关于
- 构建链支持资源：`aapt2 link --java` 生成 `R.java` 后再编译

## 1.3
- 增加版本自检日志（`target version` / `selfcheck`），速览升级导致目标缺失时会明确报警
- `ArrayList` 的构造 / `size` hook 改为懒加载，降低速览进程常驻开销

## 1.2
- 定位到真正的拦截点 `hr.c#c(int)`（`AddLauncherCardManager#getSingleCardNum`），
  在会被判超限时把计数改成 0
- 增加 `hr.c#a` / `hr.c#b` 返回码日志

## 1.1
- 反编译 `AssistantScreen.apk` 定位常驻卡片上限：`Nv.O#c` + `Nv.d.b`
- size 陷阱 + `sun.misc.Unsafe` 兜底重试；总数上限 120 → 999

## 1.0
- 初版：按资源名 / 方法名语义 hook（在混淆后的速览上匹配不到，已被 1.2 取代）
