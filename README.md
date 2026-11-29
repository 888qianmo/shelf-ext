# 速览拓展 · Shelf Ext

> LSPosed 模块：给 ColorOS / realme / OPPO「速览」补功能——解除同类卡片数量上限、自定义卡片透明度。
> 添加第 6 张时原本会提示「相同卡片添加数量达到最大值，无法继续添加。」

![界面截图](docs/screenshot.png)

<p align="center"><img src="docs/icon.png" width="120"></p>

## 功能

| 功能 | 默认 | 模块处理后 |
|---|---|---|
| 同类卡片数量（卡片市场 / 添加到速览） | 5（特殊类型 1） | 不限 |
| 常驻卡片总数 | 120 | 999 |
| 卡片透明度 | 100% | 0–100% 可调（模块里拖滑块） |

设置从模块 App 通过 `content://com.yg.shelfmax.settings/config` 传给速览/桌面进程（5 秒缓存）。

- 不伪造返回值：把「同类卡片现有数量」的判定结果改成 0，让比较通过，**后面照常走原有的入库流程**。
- 自带适配自检：进进程后打印速览版本号与四个目标类是否挂上；速览升级导致混淆名变化时日志里会明确报警，而不是静默失效。

## 环境

- 速览 `17.15.40 (170150040)`，Android 16 / ColorOS（`compileSdk 36`）
- LSPosed（或兼容的 Xposed 框架），需 root
- 只在 ColorOS 速览上验证过；其它 ROM 的同类功能不保证可用

## 安装

1. 从 [Releases](../../releases) 下载 APK（或自己构建）
2. 安装后在 LSPosed 里**启用模块**，作用域勾选「**速览**」
3. 强停速览：`adb shell am force-stop com.coloros.assistantscreen`，或「应用信息 → 强行停止」
4. 进相册 → 自选照片 → 连续添加

装好后打开模块可以看「运行状态」页，里面写着适配的版本与已 hook 的类。

## 原理

速览把「卡片市场和常驻卡片」分成两套上限，都在这份 APK（`AssistantScreen.apk`）里：

### 1. UI / provider 侧：同类 5 张

```
CardStoreSubscribeFragment#T(...)               // 详情页点「添加到速览」
AssistantContentProvider#addToLauncher(...)     // provider 侧同款校验
    v     = hr.c#c(type)     // AddLauncherCardManager#getSingleCardNum(type)，走 binder 问 launcher
    limit = (type == 0xd3ecf26) ? 1 : 5
    if (v >= limit) → 弹 string/add_card_out_of_single_type_limit
```

`hr.c#c(int)` 是普通方法，模块里在「会被判超限」时把返回值改成 0（`v >= limit` 才改），
其余情况原样返回，不影响正常逻辑。

### 2. 常驻卡片侧：同类 2 张 + 总数 120

```
AssistantContentProvider#addResidentCard
  → Nv.O#c(int,int,int,int,From,Integer,Bundle):int      // AddCardHelper
       v0 = 常驻卡片列表.size()
       if (v0 >= Nv.d.b)   return 2        // 总数上限，默认 0x78
       v0 = 同类型卡片.size()
       v5 = (OS版本 < Vv.f.a || type==0xd3ecf26) ? 1 : 2
       if (v0 >= v5)       return 1        // 同类上限（内联常量，hook 拿不到）
```

常量被编译器内联进字节码，任何 hook 都改不到，所以这里用两手：

1. 在 `Nv.O#c` 执行期间，把它内部 `new` 出来的那个 `ArrayList`（同类卡片收集表）的 `size()` 拦成 0；
2. 万一 ART 把 `size()` 内联了，返回码为 1/5 时用 `sun.misc.Unsafe` 把已有卡片的
   `CardDisplayInfo.d`（final 类型字段）临时改成 -1，用 `invokeOriginalMethod` 再跑一次，成功后立刻还原。

### 3. 兜底

- `Resources.getInteger()` 里资源名含 `max/limit` 的，返回值抬到 999；
- 卡片相关类里名字带「上限 + 数量」语义的 `int` 方法、`canAdd*` / `isFull*` 之类布尔方法，按语义改写。

### 混淆名对照（17.0.54）

| 混淆名 | 含义 |
|---|---|
| `hr.c` | `AddLauncherCardManager`（`getSingleCardNum` / `addCardToLauncher`） |
| `Nv.O` | `AddCardHelper`（`addResidentCard` 的实现） |
| `Nv.d` | 总数上限字段持有类（`b = 120`） |
| `pp.u` | `CardEffect.PopupEffect`（结果码 → toast） |

速览升级后这些名字会变，看日志里的 `selfcheck` 一行即可判断是否需要重新适配。

## 从源码构建

不需要 Gradle / Android SDK，只要 JDK 17 + `aapt2`（Debian/Ubuntu 的 `aapt` 包）就能出 APK：

```bash
bash tools/fetch-deps.sh   # 下载 r8(d8) / apksig / xposed-api / android-stub
bash build.sh              # → build/ShelfMax-1.4.apk（自签名，v2）
bash test/run-test.sh      # 7 条 hook 规则单测（纯 JVM 假 Xposed，不需要真机）
```

构建链：`aapt2 compile → aapt2 link --java → javac → d8 → 打包 → apksig v2 签名`。

- `build.sh` 默认用 `/usr/share/android-framework-res/framework-res.apk` 作为 `-I`，可用 `FW=` 覆盖；
- 首次构建会自动生成 `keystore.p12`（**已被 .gitignore 排除**，不要提交）。

## 路线图：GIF / 实况照片

调研结论：**「自选照片」的照片选择界面与卡片配置都在「相册」App（com.coloros.gallery3d，386 MB / 18 个 dex）里**，
速览侧只接收「卡片类型 + 位置」，不存图片。另外 APP 内置的 Coil **没有带 GIF 解码器**（没有 coil-gif），
即使选到 GIF 也只会解出静态帧。

所以要支持这两种格式需要两步：
1. 相册侧：放开选择器的类型过滤（把 相册 加入模块作用域）；
2. 速览侧：用平台 `ImageDecoder` 解出 `AnimatedImageDrawable`，在卡片 ImageView 上替换掉 Coil 的静态结果。

实况照片（Motion Photo = JPEG + MP4）还需要额外的视频播放层，工作量更大，暂列后续。

## 已知限制（GIF / 实况照片）

两项都做过完整定位，结论是 hook 层做不到，不是没查：

- **GIF 选不到**：相册索引里确实有 `image/gif`（2 条），但选图网格的查询白名单是
  `mime_type IN ("image/jpeg","image/heic","image/x-adobe-dng")`；该查询经
  `content://com.coloros.gallery.dataprovider.provider` 下发，这个 authority 不在相册清单、
  `dumpsys activity providers` 也查不到，模块拦不到它的 SQL。要么改相册 APK，要么等官方支持。
- **实况照片不能播放**：`local_media` 没有 motion/live 字段，相册不把"实况"当属性；卡片是
  launcher 原生 View，播放要自建视频层（解析 JPEG 尾部 MP4 + 播放器）。

GIF 的渲染链（`ImageEntity#setImageSrcInterval` → `ImageDecoder` → `AnimatedImageDrawable`）
代码仍然在，只是没有输入能走到它。

## 已知副作用

- 当同类卡片已满 5 张时，个别界面/埋点若用同一计数展示「已添加 X」，会显示 0；
- 卡片不是越多越好：数量上去后速览首屏渲染、云端同步会变慢，建议 20–30 张内；
- 模块与速览 `17.0.54` 的混淆名绑定，升级后可能失效（看 `selfcheck` 日志）；
- 透明度改动后需要重新进入速览页才会重新绑定卡片（卡片复用时由 `mp.r#P` 补设）；
- 速览的卡片实际渲染在**桌面进程**（`com.android.launcher`）里，作用域需要一并勾选。

## 排障

```bash
adb logcat -s Xposed:ShelfMax
```

正常会看到：

```
ShelfMax: attach com.coloros.assistantscreen MAX_TOTAL=999
ShelfMax: target version 17.0.54 (170000054)
ShelfMax: selfcheck ... AddLauncherCardManager=ok
ShelfMax: 同类数量 count(type=...) = 5 上限=5
ShelfMax:   -> 改成 0 放行
ShelfMax: hr.c#a(...) -> 1
```

`hr.c#a` 返回 >= 0 即成功（`addCardToLauncher` 的返回值，`-1` 才是失败）。

## 更新记录

见 [CHANGELOG.md](CHANGELOG.md)。

## 许可

[MIT](LICENSE) © YG
