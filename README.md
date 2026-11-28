# 速览卡片解锁 · ShelfMax

> LSPosed 模块：解除 ColorOS / realme / OPPO「速览」里**同一种卡片最多 5 张**（部分类型 1 张）的限制。
> 添加第 6 张时原本会提示「相同卡片添加数量达到最大值，无法继续添加。」

![界面截图](docs/screenshot.png)

<p align="center"><img src="docs/icon.png" width="120"></p>

## 功能

| 项目 | 默认 | 模块处理后 |
|---|---|---|
| 同类卡片数量（卡片市场 / 添加到速览） | 5（特殊类型 1） | 不限 |
| 常驻卡片总数 `Nv.d.b` | 120 | 999 |

- 不伪造返回值：把「同类卡片现有数量」的判定结果改成 0，让比较通过，**后面照常走原有的入库流程**。
- 自带适配自检：进进程后打印速览版本号与四个目标类是否挂上；速览升级导致混淆名变化时日志里会明确报警，而不是静默失效。

## 环境

- 速览 `17.0.54 (170000054)`，Android 16 / ColorOS（`compileSdk 36`）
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

## 已知副作用

- 当同类卡片已满 5 张时，个别界面/埋点若用同一计数展示「已添加 X」，会显示 0；
- 卡片不是越多越好：数量上去后速览首屏渲染、云端同步会变慢，建议 20–30 张内；
- 模块与速览 `17.0.54` 的混淆名绑定，升级后可能失效（看 `selfcheck` 日志）。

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
